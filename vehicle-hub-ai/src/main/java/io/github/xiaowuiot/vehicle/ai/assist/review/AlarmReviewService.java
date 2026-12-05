package io.github.xiaowuiot.vehicle.ai.assist.review;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.AiError;
import io.github.xiaowuiot.vehicle.ai.AiGate;
import io.github.xiaowuiot.vehicle.ai.AiProperties;
import io.github.xiaowuiot.vehicle.ai.assist.alarm.AlarmFeed;
import io.github.xiaowuiot.vehicle.ai.model.CallPurpose;
import io.github.xiaowuiot.vehicle.ai.model.ChatMessage;
import io.github.xiaowuiot.vehicle.ai.model.ChatRequest;
import io.github.xiaowuiot.vehicle.ai.model.ChatResponse;
import io.github.xiaowuiot.vehicle.ai.model.ContentPart;
import io.github.xiaowuiot.vehicle.ai.model.JsonOutputs;
import io.github.xiaowuiot.vehicle.ai.model.ModelGateway;
import io.github.xiaowuiot.vehicle.ai.model.ModelProfile;
import io.github.xiaowuiot.vehicle.ai.model.Prompts;
import io.github.xiaowuiot.vehicle.ai.model.ModelRole;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.core.storage.FileStore;
import io.github.xiaowuiot.vehicle.platform.archive.AttachmentFile;
import io.github.xiaowuiot.vehicle.platform.archive.AttachmentFileRepository;
import io.github.xiaowuiot.vehicle.platform.archive.SafetyAlarmRecord;
import io.github.xiaowuiot.vehicle.platform.archive.SafetyAlarmRecordRepository;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.github.xiaowuiot.vehicle.platform.common.Specs;
import io.github.xiaowuiot.vehicle.platform.security.DataScopeResolver;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

/**
 * 主动安全报警复核：附件收齐后，把报警信息和图片交给看图模型判断真报 / 误报，结果存复核表。
 * <ul>
 *   <li>「收齐」：收到的文件数达到报警记录里的附件数，或最后一个文件到达后静默 settle-delay（附件数常常不准）</li>
 *   <li>附件事件在总线消费线程里只登记，不调模型；扫描任务挑出收齐的，交给虚拟线程，同时最多 {@value #PARALLEL} 个，
 *       模型慢时其余的留在待复核表里等下一轮，表有上限，满了丢最早的</li>
 *   <li>高置信度误报可配置自动标记（只标记，不改报警记录），紧急级别永不自动处理，见 {@link ReviewPolicy}</li>
 * </ul>
 */
@Slf4j
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
public class AlarmReviewService implements SmartLifecycle {

    static final int PARALLEL = 2;
    private static final String SYSTEM = """
            你是车辆主动安全（ADAS / DSM）报警的复核员。根据报警信息和终端抓拍的图片，判断这条报警是真实的危险行为还是误报。
            常见误报：驾驶员戴墨镜或光线反射被识别为闭眼；正常转头看后视镜被识别为分心；手放在脸旁被识别为打电话；
            车道线模糊被识别为偏离；图片里根本看不到驾驶员或前方道路。
            输出 JSON：{"verdict": "REAL" | "FALSE_ALARM" | "UNCERTAIN", "confidence": 0 到 1 的小数, "reason": "一两句话说明依据"}。
            图片看不清、和报警类型无关或证据不足时用 UNCERTAIN。
            """;

    private final EventBus bus;
    private final AiGate gate;
    private final AiProperties props;
    private final ModelGateway gateway;
    private final AlarmReviewRepository reviews;
    private final SafetyAlarmRecordRepository safetyAlarms;
    private final AttachmentFileRepository attachments;
    private final FileStore files;
    private final AlarmFeed alarmFeed;
    private final DataScopeResolver scopes;
    private final AccessGuard guard;
    private final JsonMapper json;
    private final Clock clock;
    private final Map<String, Bundle> pending = new ConcurrentHashMap<>();
    private final Semaphore slots = new Semaphore(PARALLEL);
    private volatile EventBus.Subscription subscription;

    public AlarmReviewService(EventBus bus, AiGate gate, AiProperties props, ModelGateway gateway,
                              AlarmReviewRepository reviews, SafetyAlarmRecordRepository safetyAlarms,
                              AttachmentFileRepository attachments, FileStore files, AlarmFeed alarmFeed,
                              DataScopeResolver scopes, AccessGuard guard, JsonMapper json, Clock clock) {
        this.bus = bus;
        this.gate = gate;
        this.props = props;
        this.gateway = gateway;
        this.reviews = reviews;
        this.safetyAlarms = safetyAlarms;
        this.attachments = attachments;
        this.files = files;
        this.alarmFeed = alarmFeed;
        this.scopes = scopes;
        this.guard = guard;
        this.json = json;
        this.clock = clock;
    }

    public record FileRef(String fileName, String fileKey, long size) {
    }

    /** 一条报警正在收的附件。 */
    static final class Bundle {
        final String alarmKey;
        final Instant firstAt;
        volatile String alarmNo;
        volatile DeviceRef device;
        volatile Instant lastAt;
        volatile Integer expected;
        final List<FileRef> files = new ArrayList<>();

        Bundle(String alarmKey, Instant at) {
            this.alarmKey = alarmKey;
            this.firstAt = at;
            this.lastAt = at;
        }
    }

    public record ReviewView(long id, String alarmKey, String alarmNo, Long safetyAlarmId, String terminalId,
                             Long vehicleId, String plateNo, String category, String typeName, int level, int imageCount,
                             AlarmReview.Status status, AlarmReview.Verdict verdict, Double confidence, String reason,
                             String model, String error, boolean autoMarked, Instant occurredAt, Instant reviewedAt) {
    }

    // ======================= 收附件 =======================

    void onAttachment(HubEvent event) {
        if (!(event instanceof HubEvent.AttachmentReceived a) || a.alarmKey() == null) {
            return;
        }
        Instant now = clock.instant();
        Bundle b = pending.computeIfAbsent(a.alarmKey(), k -> new Bundle(k, now));
        synchronized (b.files) {
            b.files.add(new FileRef(a.fileName(), a.fileKey(), a.size()));
        }
        b.alarmNo = a.alarmNo();
        b.device = a.device();
        b.lastAt = now;
        if (pending.size() > props.getReview().getMaxPending()) {
            pending.values().stream().min(Comparator.comparing(x -> x.firstAt))
                    .ifPresent(oldest -> {
                        pending.remove(oldest.alarmKey, oldest);
                        log.warn("待复核报警超过上限 {}，丢弃最早的 {}", props.getReview().getMaxPending(), oldest.alarmKey);
                    });
        }
    }

    /** 每 5 秒挑出附件收齐的报警去复核。 */
    @Scheduled(fixedDelay = 5_000, initialDelay = 5_000)
    public void sweep() {
        if (subscription == null || pending.isEmpty()) {
            return;
        }
        Instant now = clock.instant();
        Duration settle = props.getReview().getSettleDelay();
        for (Bundle b : List.copyOf(pending.values())) {
            if (b.expected == null) {
                b.expected = record(b.alarmKey).map(SafetyAlarmRecord::getAttachmentCount).orElse(null);
            }
            int received;
            synchronized (b.files) {
                received = b.files.size();
            }
            boolean complete = b.expected != null && b.expected > 0 && received >= b.expected;
            if (!complete && Duration.between(b.lastAt, now).compareTo(settle) < 0) {
                continue;
            }
            if (!slots.tryAcquire()) {
                return;
            }
            if (!pending.remove(b.alarmKey, b)) {
                slots.release();
                continue;
            }
            Thread.ofVirtual().name("vh-ai-review-" + b.alarmKey).start(() -> {
                try {
                    List<FileRef> list;
                    synchronized (b.files) {
                        list = List.copyOf(b.files);
                    }
                    review(b.alarmKey, b.alarmNo, b.device, list);
                } catch (RuntimeException e) {
                    log.warn("报警 {} 复核出错", b.alarmKey, e);
                } finally {
                    slots.release();
                }
            });
        }
    }

    // ======================= 复核 =======================

    /** 人工触发重新复核：按库里的附件记录重来，在当前用户身份下执行。 */
    public ReviewView rerun(String alarmKey) {
        gate.requireEnabled();
        List<AttachmentFile> list = attachments.findByAlarmKeyOrderByOccurredAtAsc(alarmKey);
        SafetyAlarmRecord record = record(alarmKey).orElse(null);
        String terminalId = !list.isEmpty() ? list.getFirst().getTerminalId() : record == null ? null : record.getTerminalId();
        if (terminalId == null) {
            throw BizException.notFound(Messages.get("ai.review.attachment"));
        }
        guard.checkTerminal(terminalId);
        if (!gateway.available(ModelRole.VISION)) {
            throw BizException.i18n(AiError.MODEL_NOT_CONFIGURED, "ai.model.visionMissing");
        }
        AttachmentFile first = list.isEmpty() ? null : list.getFirst();
        DeviceRef device = new DeviceRef(terminalId, null, first != null ? first.getVehicleId() : record.getVehicleId(),
                null, null, null, first != null ? first.getOrgId() : record.getOrgId());
        return view(review(alarmKey, first == null ? null : first.getAlarmNo(), device,
                list.stream().map(f -> new FileRef(f.getFileName(), f.getFileKey(), f.getSize())).toList()));
    }

    AlarmReview review(String alarmKey, String alarmNo, DeviceRef device, List<FileRef> received) {
        SafetyAlarmRecord record = record(alarmKey).orElse(null);
        AlarmReview r = reviews.findByAlarmKey(alarmKey).orElseGet(AlarmReview::new);
        r.setAlarmKey(alarmKey);
        r.setAlarmNo(alarmNo);
        r.setTerminalId(device.terminalId());
        r.setVehicleId(device.vehicleId());
        r.setOrgId(device.orgId());
        r.setPlateNo(device.plateNo());
        r.setAutoMarked(false);
        r.setVerdict(null);
        r.setConfidence(null);
        r.setReason(null);
        r.setError(null);
        if (record != null) {
            r.setSafetyAlarmId(record.getId());
            r.setCategory(record.getCategory() == null ? null : record.getCategory().name());
            r.setTypeName(record.getTypeName());
            r.setLevel(record.getLevel());
            r.setOccurredAt(record.getOccurredAt());
            r.setVehicleId(r.getVehicleId() == null ? record.getVehicleId() : r.getVehicleId());
            r.setOrgId(r.getOrgId() == null ? record.getOrgId() : r.getOrgId());
        }
        List<ContentPart> images = images(received);
        r.setImageCount(images.size());
        r.setReviewedAt(clock.instant());
        Optional<ModelProfile> profile = gateway.profile(ModelRole.VISION);
        if (images.isEmpty() || profile.isEmpty()) {
            r.setStatus(AlarmReview.Status.SKIPPED);
            r.setError(Messages.get(images.isEmpty() ? "ai.review.noImages" : "ai.review.noVisionModel"));
            return reviews.save(r);
        }
        r.setModel(profile.get().model());
        try {
            List<ContentPart> parts = new ArrayList<>();
            parts.add(new ContentPart.Text(describe(record, device)));
            parts.addAll(images);
            ChatResponse resp = gateway.call(new ChatRequest(CallPurpose.REVIEW, Prompts.withLanguage(SYSTEM),
                    List.of(new ChatMessage.User(parts)), List.of(), true, 1024), null);
            JsonNode out = JsonOutputs.object(json, resp.text())
                    .orElseThrow(() -> new BizException(AiError.MODEL_OUTPUT_INVALID));
            AlarmReview.Verdict verdict = verdict(out.path("verdict").asString(""));
            double confidence = Math.clamp(out.path("confidence").asDouble(0), 0.0, 1.0);
            r.setStatus(AlarmReview.Status.DONE);
            r.setVerdict(verdict);
            r.setConfidence(confidence);
            r.setReason(abbreviate(out.path("reason").asString(""), 1000));
            Integer platformLevel = record == null ? null : alarmFeed.near(device.terminalId(), record.getOccurredAt(), 120)
                    .stream().map(AlarmFeed.AlarmEntry::level).max(Integer::compare).orElse(null);
            ReviewPolicy.Decision decision = ReviewPolicy.of(props.getReview()).decide(verdict, confidence,
                    r.getLevel(), platformLevel);
            r.setAutoMarked(decision.autoMark());
            log.info("报警 {}（{}）复核：{} 置信度 {}，{}", alarmKey, r.getTypeName(), verdict, confidence, decision.reason());
        } catch (BizException e) {
            r.setStatus(AlarmReview.Status.FAILED);
            r.setError(abbreviate(e.getMessage(), 480));
        }
        return reviews.save(r);
    }

    private String describe(SafetyAlarmRecord record, DeviceRef device) {
        if (record == null) {
            return Messages.get("ai.review.describeNoRecord").formatted(device.terminalId());
        }
        return Messages.get("ai.review.describe").formatted(
                record.getCategory(), record.getTypeName(), record.getTypeCode(), record.getLevel(),
                record.getSpeed() == null ? Messages.get("ai.diag.unknown") : record.getSpeed(), record.getOccurredAt());
    }

    private List<ContentPart> images(List<FileRef> received) {
        List<ContentPart> out = new ArrayList<>();
        for (FileRef f : received) {
            if (out.size() >= props.getReview().getMaxImages()) {
                break;
            }
            String mediaType = mediaType(f.fileName());
            if (mediaType == null || f.size() > props.getReview().getMaxImageBytes() || f.fileKey() == null) {
                continue;
            }
            try {
                Optional<InputStream> in = files.open(f.fileKey());
                if (in.isEmpty()) {
                    continue;
                }
                try (InputStream s = in.get()) {
                    byte[] bytes = s.readNBytes((int) props.getReview().getMaxImageBytes() + 1);
                    if (bytes.length > 0 && bytes.length <= props.getReview().getMaxImageBytes()) {
                        out.add(new ContentPart.Image(mediaType, Base64.getEncoder().encodeToString(bytes)));
                    }
                }
            } catch (IOException e) {
                log.debug("读取报警附件 {} 失败：{}", f.fileKey(), e.toString());
            }
        }
        return out;
    }

    static String mediaType(String fileName) {
        String n = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (n.endsWith(".png")) {
            return "image/png";
        }
        return null;
    }

    static AlarmReview.Verdict verdict(String text) {
        return switch (text.strip().toUpperCase(Locale.ROOT)) {
            case "REAL", "TRUE" -> AlarmReview.Verdict.REAL;
            case "FALSE_ALARM", "FALSE" -> AlarmReview.Verdict.FALSE_ALARM;
            default -> AlarmReview.Verdict.UNCERTAIN;
        };
    }

    private Optional<SafetyAlarmRecord> record(String alarmKey) {
        return safetyAlarms.findAll(Specs.<SafetyAlarmRecord>eq("alarmKey", alarmKey),
                PageRequest.of(0, 1, Sort.by(Sort.Direction.DESC, "occurredAt"))).stream().findFirst();
    }

    // ======================= 查询 =======================

    public PageResult<ReviewView> page(AlarmReview.Verdict verdict, Boolean autoMarked, String terminalId, Instant from,
                                       Instant to, PageQuery page) {
        Specification<AlarmReview> spec = scopes.current().<AlarmReview>spec("orgId")
                .and(Specs.eq("verdict", verdict)).and(Specs.eq("autoMarked", autoMarked))
                .and(Specs.eq("terminalId", terminalId)).and(Specs.between("reviewedAt", from, to));
        return PageQuery.result(reviews.findAll(spec, page.pageable(Sort.by(Sort.Direction.DESC, "reviewedAt"))),
                AlarmReviewService::view);
    }

    public ReviewView get(String alarmKey) {
        AlarmReview r = reviews.findByAlarmKey(alarmKey).orElseThrow(() -> BizException.notFound(Messages.get("ai.review.result")));
        guard.checkTerminal(r.getTerminalId());
        return view(r);
    }

    /** 按报警标识号批量取复核结论（报警查询工具用）。 */
    public Map<String, AlarmReview> byKeys(List<String> alarmKeys) {
        Map<String, AlarmReview> map = new HashMap<>();
        if (!alarmKeys.isEmpty()) {
            reviews.findByAlarmKeyIn(alarmKeys).forEach(r -> map.put(r.getAlarmKey(), r));
        }
        return map;
    }

    static ReviewView view(AlarmReview r) {
        return new ReviewView(r.getId(), r.getAlarmKey(), r.getAlarmNo(), r.getSafetyAlarmId(), r.getTerminalId(),
                r.getVehicleId(), r.getPlateNo(), r.getCategory(), r.getTypeName(), r.getLevel(), r.getImageCount(),
                r.getStatus(), r.getVerdict(), r.getConfidence(), r.getReason(), r.getModel(), r.getError(),
                r.isAutoMarked(), r.getOccurredAt(), r.getReviewedAt());
    }

    private static String abbreviate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    // ======================= 生命周期 =======================

    @Override
    public void start() {
        if (gate.enabled() && props.getReview().isEnabled()) {
            subscription = bus.subscribe(EventBus.Spec.of("ai-alarm-review", EventType.ATTACHMENT).capacity(10_000),
                    this::onAttachment);
        }
    }

    @Override
    public void stop() {
        EventBus.Subscription s = subscription;
        subscription = null;
        if (s != null) {
            s.close();
        }
    }

    @Override
    public boolean isRunning() {
        return subscription != null;
    }
}

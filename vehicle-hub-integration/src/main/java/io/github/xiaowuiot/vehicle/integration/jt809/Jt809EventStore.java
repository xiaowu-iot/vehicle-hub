package io.github.xiaowuiot.vehicle.integration.jt809;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/**
 * 809 往来事件的存取。上下级两个角色共用：查岗、督办要人处理，带应答时限；其余是自动处理的记录。
 */
@Slf4j
@Component
@ConditionalOnHubRole(HubRole.INTEGRATION)
@RequiredArgsConstructor
public class Jt809EventStore {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    /**
     * 事件的接口视图。
     *
     * @param msgType          子业务类型，十六进制如 0x9301
     * @param remainingSeconds 待处理事件离应答时限还有多少秒，过期为 0，没有时限为空
     */
    public record View(Long id, Jt809Event.Role role, Long linkId, Jt809EventKind kind, String msgType, String plateNo,
                       Integer plateColor, Long refId, String content, Map<String, Object> detail,
                       Jt809Event.Status status, Instant deadlineAt, Long remainingSeconds, Instant handledAt,
                       String handledBy, String answer, String fileKey, Instant createdAt) {
    }

    /**
     * 新事件。
     *
     * @param detail 原始字段，存成 JSON
     */
    public record Draft(Jt809Event.Role role, long linkId, Jt809EventKind kind, int msgType, String plateNo,
                        Integer plateColor, Long refId, String content, Object detail, Jt809Event.Status status,
                        Instant deadlineAt) {
    }

    private final Jt809EventRepository repository;
    private final JsonMapper json;
    private final Clock clock;

    @Transactional
    public Jt809Event record(Draft d) {
        Jt809Event e = new Jt809Event();
        e.setRole(d.role());
        e.setLinkId(d.linkId());
        e.setKind(d.kind());
        e.setMsgType(d.msgType());
        e.setPlateNo(d.plateNo() == null ? null : d.plateNo().trim());
        e.setPlateColor(d.plateColor());
        e.setRefId(d.refId());
        e.setContent(abbreviate(d.content(), 1000));
        e.setDetail(d.detail() == null ? null : json.writeValueAsString(d.detail()));
        e.setStatus(d.status());
        e.setDeadlineAt(d.deadlineAt());
        return repository.save(e);
    }

    @Transactional
    public void finish(long id, Jt809Event.Status status, String answer, String handledBy, String fileKey) {
        repository.findById(id).ifPresent(e -> {
            e.setStatus(status);
            e.setAnswer(abbreviate(answer, 1000));
            e.setHandledBy(handledBy);
            e.setHandledAt(clock.instant());
            if (fileKey != null) {
                e.setFileKey(fileKey);
            }
        });
    }

    @Transactional(readOnly = true)
    public Jt809Event get(long id) {
        return repository.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("jt809.event")));
    }

    @Transactional(readOnly = true)
    public Optional<Jt809Event> findRef(Jt809Event.Role role, long linkId, Jt809EventKind kind, long refId) {
        return repository.findFirstByRoleAndLinkIdAndKindAndRefIdOrderByIdDesc(role, linkId, kind, refId);
    }

    @Transactional(readOnly = true)
    public PageResult<View> search(Jt809Event.Role role, Long linkId, Jt809EventKind kind, Jt809Event.Status status,
                                   int page, int size) {
        Page<Jt809Event> p = repository.search(role, linkId, kind, status,
                PageRequest.of(Math.max(1, page) - 1, Math.clamp(size, 1, 200)));
        return new PageResult<>(p.getContent().stream().map(this::view).toList(), p.getTotalElements(),
                Math.max(1, page), Math.clamp(size, 1, 200));
    }

    public View view(Jt809Event e) {
        Long remaining = null;
        if (e.getDeadlineAt() != null && e.getStatus() == Jt809Event.Status.PENDING) {
            remaining = Math.max(0, Duration.between(clock.instant(), e.getDeadlineAt()).toSeconds());
        }
        Map<String, Object> detail = null;
        if (e.getDetail() != null) {
            try {
                detail = json.readValue(e.getDetail(), MAP);
            } catch (RuntimeException ex) {
                detail = Map.of("raw", e.getDetail());
            }
        }
        return new View(e.getId(), e.getRole(), e.getLinkId(), e.getKind(), "0x%04X".formatted(e.getMsgType()),
                e.getPlateNo(), e.getPlateColor(), e.getRefId(), e.getContent(), detail, e.getStatus(), e.getDeadlineAt(),
                remaining, e.getHandledAt(), e.getHandledBy(), e.getAnswer(), e.getFileKey(), e.getCreatedAt());
    }

    /** 每 30 秒把过了时限的查岗、督办标成过期。 */
    @Scheduled(fixedDelayString = "PT30S", initialDelayString = "PT30S")
    public void expire() {
        int n = repository.expire(clock.instant(), Jt809Event.Status.PENDING, Jt809Event.Status.EXPIRED);
        if (n > 0) {
            log.warn("809：{} 条查岗 / 督办超过应答时限未处理", n);
        }
    }

    private static String abbreviate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}

package io.github.xiaowuiot.vehicle.ai.screen;

import io.github.xiaowuiot.vehicle.ai.AiGate;
import io.github.xiaowuiot.vehicle.ai.assist.review.AlarmReview;
import io.github.xiaowuiot.vehicle.ai.assist.review.AlarmReviewRepository;
import io.github.xiaowuiot.vehicle.ai.model.CallPurpose;
import io.github.xiaowuiot.vehicle.ai.model.ChatRequest;
import io.github.xiaowuiot.vehicle.ai.model.ChatResponse;
import io.github.xiaowuiot.vehicle.ai.model.JsonOutputs;
import io.github.xiaowuiot.vehicle.ai.model.ModelGateway;
import io.github.xiaowuiot.vehicle.ai.model.ModelProfile;
import io.github.xiaowuiot.vehicle.ai.model.ModelRole;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.geo.CoordinateSystem;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.platform.alarm.AlarmService;
import io.github.xiaowuiot.vehicle.platform.alarm.HandleStatus;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.github.xiaowuiot.vehicle.platform.monitor.MonitorService;
import io.github.xiaowuiot.vehicle.platform.screen.ScreenService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 大屏的 AI 能力：值班播报（一段适合朗读的态势小结）和报警处置建议。
 * <p>
 * 都不依赖模型也能用：AI 没启用或没配对话模型时，播报用模板拼句子、处置建议按规则给（{@link AlarmAdviceRules}）；
 * 配了模型就由模型写，模型的处置建议再过一遍规则护栏（紧急报警不允许建议忽略 / 误报）。
 * 这里只给建议，真正的处置和下发提醒由值班员在大屏上点了才执行（走平台原有的处置和指令接口，权限照旧）。
 */
@Slf4j
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class ScreenAiService {

    static final int SERIOUS_ALARMS = 5;
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private static final String BRIEFING_SYSTEM = """
            你是车辆监控中心的值班播报员。根据给出的实时统计（JSON），写一段给值班大厅语音播报的态势小结。
            要求：口语化、适合朗读；80 到 150 字；先说整体（车辆在线、行驶情况），再说今天的报警和待处理情况，
            有严重或紧急报警时点出车牌和类型并提醒尽快处置；没有异常就简短说明运行平稳。
            只输出播报正文，不要标题、不要 Markdown、不要列表符号、不要编造数据里没有的内容。
            """;

    private static final String ADVICE_SYSTEM = """
            你是车辆监控中心的报警处置助手。根据报警信息、车辆当前状态、这辆车最近的报警次数和 AI 图片复核结论，
            给值班员一个处置建议。平台报警级别：1 提示 2 一般 3 严重 4 紧急。
            处置结果只能是：CONFIRMED（确认，需要干预）、FALSE_ALARM（误报）、IGNORED（忽略）、RESOLVED（已处理 / 已知悉）。
            紧急报警不能建议忽略或误报。没有图片复核结论时不要断定误报。
            输出 JSON：{"risk": "LOW" | "MEDIUM" | "HIGH", "result": 处置结果, "summary": "一两句话的研判",
            "steps": ["建议的处置步骤，2 到 4 条"], "remark": "写进处置记录的说明，不超过 100 字",
            "driverMessage": "下发给驾驶员的语音提醒，不超过 30 字，不需要提醒时为空字符串"}。
            """;

    private final AiGate gate;
    private final ModelGateway gateway;
    private final ScreenService screen;
    private final AlarmService alarms;
    private final MonitorService monitor;
    private final AlarmReviewRepository reviews;
    private final JsonMapper json;
    private final Clock clock;
    private final ZoneId zone;

    /** @param ai 是否由模型生成（false 是模板 / 规则） */
    public record Briefing(String text, boolean ai, String model, Instant generatedAt) {
    }

    public record Advice(long alarmId, AlarmAdviceRules.Risk risk, HandleStatus result, String summary,
                         List<String> steps, String remark, String driverMessage, boolean ai, String model,
                         Instant generatedAt) {
    }

    // ======================= 播报 =======================

    public Briefing briefing() {
        ScreenService.ScreenStats stats = screen.stats();
        List<AlarmService.AlarmView> serious = seriousAlarms();
        if (modelReady()) {
            try {
                Map<String, Object> facts = new LinkedHashMap<>();
                facts.put("time", LocalTime.now(clock.withZone(zone)).format(HH_MM));
                facts.put("vehicles", stats.vehicles());
                facts.put("today", stats.today());
                facts.put("alarmLevels", stats.alarmLevels());
                facts.put("alarmTypes", stats.alarmTypes());
                facts.put("seriousUnhandled", serious.stream().map(a -> Map.of("plateNo", String.valueOf(a.plateNo()),
                        "type", a.typeName(), "level", a.level(), "startedAt", a.startedAt().toString())).toList());
                ChatResponse resp = gateway.call(ChatRequest.simple(CallPurpose.SCREEN_BRIEFING, BRIEFING_SYSTEM,
                        json.writeValueAsString(facts), false), null);
                String text = clean(resp.text());
                if (!text.isBlank()) {
                    return new Briefing(text, true, resp.model(), clock.instant());
                }
            } catch (BizException e) {
                log.warn("大屏播报调用模型失败，改用模板：{}", e.getMessage());
            }
        }
        return new Briefing(template(stats, serious, LocalTime.now(clock.withZone(zone))), false, null, clock.instant());
    }

    /** 今天还没处置的严重、紧急报警，级别高的、新的在前。 */
    private List<AlarmService.AlarmView> seriousAlarms() {
        Instant start = clock.instant().atZone(zone).toLocalDate().atStartOfDay(zone).toInstant();
        var q = new AlarmService.AlarmQuery(null, null, null, null, null, null, 3, null, HandleStatus.UNHANDLED,
                start, null, null);
        return alarms.page(q, PageQuery.of(1, SERIOUS_ALARMS)).items().stream()
                .sorted((a, b) -> a.level() != b.level() ? b.level() - a.level() : b.startedAt().compareTo(a.startedAt()))
                .toList();
    }

    /** 没有模型时的播报：把数字排成句子。 */
    static String template(ScreenService.ScreenStats s, List<AlarmService.AlarmView> serious, LocalTime now) {
        var v = s.vehicles();
        var d = s.today();
        double rate = v.total() == 0 ? 0 : v.online() * 100.0 / v.total();
        StringBuilder sb = new StringBuilder(Messages.get("ai.briefing.vehicles", now.format(HH_MM),
                String.valueOf(v.total()), String.valueOf(v.online()), String.format("%.1f", rate),
                String.valueOf(v.driving())));
        if (d.mileageKm() > 0) {
            sb.append(Messages.get("ai.briefing.mileage", String.format("%.1f", d.mileageKm())));
        }
        if (d.alarms() == 0) {
            sb.append(Messages.get("ai.briefing.noAlarm"));
        } else {
            sb.append(Messages.get("ai.briefing.alarms", String.valueOf(d.alarms()), String.valueOf(d.unhandled()),
                    String.format("%.0f", d.handleRate())));
            if (!s.alarmTypes().isEmpty()) {
                var top = s.alarmTypes().getFirst();
                sb.append(Messages.get("ai.briefing.topType", top.label() == null ? top.key() : top.label(),
                        String.valueOf(top.count())));
            }
        }
        if (!serious.isEmpty()) {
            List<String> names = new ArrayList<>();
            for (var a : serious.subList(0, Math.min(3, serious.size()))) {
                names.add(Messages.get("ai.briefing.seriousItem", a.plateNo() == null ? a.terminalId() : a.plateNo(),
                        a.typeName()));
            }
            sb.append(Messages.get("ai.briefing.serious", String.valueOf(serious.size()),
                    String.join(Messages.get("ai.briefing.separator"), names)));
        } else if (v.alarming() == 0) {
            sb.append(Messages.get("ai.briefing.calm"));
        }
        return sb.toString();
    }

    // ======================= 处置建议 =======================

    public Advice advice(long alarmId) {
        AlarmService.AlarmView a = alarms.detail(alarmId, CoordinateSystem.WGS84).alarm();
        MonitorService.VehicleStatusView status = a.vehicleId() == null ? null
                : monitor.detail(a.vehicleId(), CoordinateSystem.WGS84).status();
        int recent = recentCount(a);
        Optional<AlarmReview> review = a.alarmKey() == null ? Optional.empty() : reviews.findByAlarmKey(a.alarmKey());
        var facts = new AlarmAdviceRules.Facts(a.plateNo(), a.typeName(), a.level(), a.active(),
                status == null ? a.startSpeed() : status.speed(), recent,
                review.map(AlarmReview::getVerdict).orElse(null), review.map(AlarmReview::getConfidence).orElse(null));
        if (modelReady()) {
            try {
                Optional<AlarmAdviceRules.Advice> fromModel = askModel(a, status, recent, review);
                if (fromModel.isPresent()) {
                    var g = AlarmAdviceRules.guard(fromModel.get(), a.level());
                    return new Advice(alarmId, g.risk(), g.result(), g.summary(), g.steps(), g.remark(),
                            g.driverMessage(), true, gateway.profile(ModelRole.CHAT).map(ModelProfile::model).orElse(null),
                            clock.instant());
                }
            } catch (BizException e) {
                log.warn("报警 {} 处置建议调用模型失败，改用规则：{}", alarmId, e.getMessage());
            }
        }
        var r = AlarmAdviceRules.advise(facts);
        return new Advice(alarmId, r.risk(), r.result(), r.summary(), r.steps(), r.remark(), r.driverMessage(),
                false, null, clock.instant());
    }

    private int recentCount(AlarmService.AlarmView a) {
        if (a.vehicleId() == null) {
            return 1;
        }
        var q = new AlarmService.AlarmQuery(a.vehicleId(), null, null, null, null, null, null, null, null,
                clock.instant().minus(Duration.ofHours(24)), null, null);
        return (int) Math.max(1, alarms.stats(q, AlarmService.GroupBy.LEVEL).total());
    }

    private Optional<AlarmAdviceRules.Advice> askModel(AlarmService.AlarmView a, MonitorService.VehicleStatusView status,
                                                       int recent, Optional<AlarmReview> review) {
        Map<String, Object> facts = new LinkedHashMap<>();
        Map<String, Object> alarm = new LinkedHashMap<>();
        alarm.put("plateNo", a.plateNo());
        alarm.put("type", a.typeName());
        alarm.put("level", a.level());
        alarm.put("source", a.source());
        alarm.put("active", a.active());
        alarm.put("startedAt", a.startedAt());
        alarm.put("durationSeconds", a.durationSeconds());
        alarm.put("startSpeed", a.startSpeed());
        alarm.put("maxSpeed", a.maxSpeed());
        alarm.put("hits", a.hits());
        alarm.put("detail", a.detail());
        facts.put("alarm", alarm);
        if (status != null) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("online", status.online());
            s.put("speed", status.speed());
            s.put("accOn", status.accOn());
            s.put("driverName", status.driverName());
            s.put("locatedAt", status.locatedAt());
            facts.put("vehicleNow", s);
        }
        facts.put("alarmsLast24h", recent);
        review.ifPresent(r -> facts.put("imageReview", Map.of("verdict", String.valueOf(r.getVerdict()),
                "confidence", r.getConfidence() == null ? 0 : r.getConfidence(),
                "reason", r.getReason() == null ? "" : r.getReason())));
        ChatResponse resp = gateway.call(ChatRequest.simple(CallPurpose.ALARM_ADVICE,
                ADVICE_SYSTEM + JsonOutputs.INSTRUCTION, json.writeValueAsString(facts), true), null);
        return JsonOutputs.object(json, resp.text()).flatMap(ScreenAiService::parseAdvice);
    }

    /** 模型的 JSON → 建议；关键字段不合格返回空（改用规则）。 */
    static Optional<AlarmAdviceRules.Advice> parseAdvice(JsonNode n) {
        try {
            var risk = AlarmAdviceRules.Risk.valueOf(n.path("risk").asString("").toUpperCase());
            var result = HandleStatus.valueOf(n.path("result").asString("").toUpperCase());
            if (result == HandleStatus.UNHANDLED) {
                return Optional.empty();
            }
            String summary = n.path("summary").asString("").strip();
            String remark = n.path("remark").asString("").strip();
            if (summary.isEmpty() || remark.isEmpty()) {
                return Optional.empty();
            }
            List<String> steps = new ArrayList<>();
            n.path("steps").forEach(s -> {
                String text = s.asString("").strip();
                if (!text.isEmpty() && steps.size() < 6) {
                    steps.add(text);
                }
            });
            String driver = n.path("driverMessage").asString("").strip();
            return Optional.of(new AlarmAdviceRules.Advice(risk, result, summary, steps,
                    remark.length() > 500 ? remark.substring(0, 500) : remark, driver.isEmpty() ? null : driver));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private boolean modelReady() {
        return gate.enabled() && gateway.available(ModelRole.CHAT);
    }

    /** 去掉模型可能带上的 Markdown 符号，播报只要纯文字。 */
    static String clean(String text) {
        if (text == null) {
            return "";
        }
        return text.replaceAll("(?m)^\\s*(#+\\s*|[-*•]\\s+|\\d+[.、]\\s*)", "").replace("**", "").replaceAll("\\s*\\n+\\s*", " ")
                .strip();
    }
}

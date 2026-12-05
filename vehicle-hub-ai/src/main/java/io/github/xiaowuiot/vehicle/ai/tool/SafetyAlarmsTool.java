package io.github.xiaowuiot.vehicle.ai.tool;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.agent.AgentTool;
import io.github.xiaowuiot.vehicle.ai.agent.Schemas;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolResult;
import io.github.xiaowuiot.vehicle.ai.assist.alarm.AlarmFeed;
import io.github.xiaowuiot.vehicle.ai.assist.review.AlarmReview;
import io.github.xiaowuiot.vehicle.ai.assist.review.AlarmReviewService;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.model.SafetyAlarm;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.platform.archive.SafetyAlarmRecord;
import io.github.xiaowuiot.vehicle.platform.archive.SafetyAlarmRecordRepository;
import io.github.xiaowuiot.vehicle.platform.common.Specs;
import io.github.xiaowuiot.vehicle.platform.security.DataScopeResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * 报警查询：主动安全报警记录（附带 AI 复核结论）+ 最近的平台报警事件。总数由数据库算，不让模型数。
 */
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class SafetyAlarmsTool implements AgentTool {

    private static final JsonNode SCHEMA = VehicleLocator.targetParams(Schemas.object())
            .string("from", "开始" + TimeArgs.HINT + "，默认 24 小时前", 32)
            .string("to", "结束" + TimeArgs.HINT + "，默认现在", 32)
            .enumeration("category", "主动安全类别：ADAS 驾驶辅助 / DSM 驾驶员状态 / TPMS 胎压 / BSD 盲区", "ADAS", "DSM", "TPMS", "BSD")
            .integer("limit", "最多列出几条，默认 20", 1, 50)
            .build();

    private final VehicleLocator locator;
    private final SafetyAlarmRecordRepository records;
    private final AlarmReviewService reviews;
    private final AlarmFeed alarmFeed;
    private final DataScopeResolver scopes;
    private final AccessGuard guard;
    private final ZoneId zone;
    private final Clock clock;

    /**
     * @param aiVerdict    AI 复核结论 REAL / FALSE_ALARM / UNCERTAIN，没复核为空
     * @param aiConfidence 复核置信度
     */
    public record SafetyItem(long id, String plateNo, String terminalId, String category, String typeName, int level,
                             Double speed, Double lng, Double lat, Instant occurredAt, int attachmentCount,
                             String aiVerdict, Double aiConfidence) {
    }

    /**
     * @param safetyTotal    时间范围内主动安全报警总数
     * @param platformAlarms 最近的平台报警事件（内存里最近的，不是全量）
     */
    public record Result(Instant from, Instant to, long safetyTotal, List<SafetyItem> safetyAlarms,
                         List<AlarmFeed.AlarmEntry> platformAlarms) {
    }

    @Override
    public String name() {
        return "query_alarms";
    }

    @Override
    public String description() {
        return "查询报警：时间范围内的主动安全报警（ADAS / DSM / TPMS / BSD）总数和明细（含 AI 复核结论），"
                + "以及最近的平台报警事件（超速、疲劳、离线、围栏等）。可以按车辆和类别筛选，时间范围最长 31 天。";
    }

    @Override
    public JsonNode inputSchema() {
        return SCHEMA;
    }

    @Override
    public boolean readOnly() {
        return true;
    }

    @Override
    public String permission() {
        return "alarm:view";
    }

    @Override
    public ToolResult invoke(JsonNode args, ToolContext ctx) {
        TimeArgs.Range r = TimeArgs.range(args, zone, clock.instant(), Duration.ofHours(24), Duration.ofDays(31));
        boolean targeted = args.hasNonNull("vehicleId") || args.hasNonNull("plateNo") || args.hasNonNull("terminalId");
        VehicleLocator.Target t = targeted ? locator.locate(args) : null;
        int limit = args.path("limit").asInt(20);

        Specification<SafetyAlarmRecord> spec = scopes.current().<SafetyAlarmRecord>spec("orgId")
                .and(Specs.between("occurredAt", r.from(), r.to()))
                .and(Specs.eq("category", args.hasNonNull("category") ? SafetyAlarm.Category.valueOf(args.get("category").asString()) : null));
        if (t != null) {
            spec = spec.and(t.vehicleId() != null ? Specs.eq("vehicleId", t.vehicleId()) : Specs.eq("terminalId", t.terminalId()));
        }
        Page<SafetyAlarmRecord> page = records.findAll(spec, PageRequest.of(0, limit, Sort.by(Sort.Direction.DESC, "occurredAt")));
        Map<String, AlarmReview> verdicts = reviews.byKeys(page.getContent().stream()
                .map(SafetyAlarmRecord::getAlarmKey).filter(k -> k != null).toList());
        List<SafetyItem> items = page.getContent().stream().map(a -> {
            AlarmReview rv = a.getAlarmKey() == null ? null : verdicts.get(a.getAlarmKey());
            return new SafetyItem(a.getId(), t == null ? null : t.plateNo(), a.getTerminalId(),
                    a.getCategory() == null ? null : a.getCategory().name(), a.getTypeName(), a.getLevel(), a.getSpeed(),
                    a.getLng(), a.getLat(), a.getOccurredAt(), a.getAttachmentCount(),
                    rv == null || rv.getVerdict() == null ? null : rv.getVerdict().name(), rv == null ? null : rv.getConfidence());
        }).toList();

        Predicate<Long> orgs = guard.orgFilter();
        List<AlarmFeed.AlarmEntry> platform = alarmFeed.recent(e -> orgs.test(e.orgId())
                && e.at() != null && !e.at().isBefore(r.from()) && !e.at().isAfter(r.to())
                && (t == null || t.vehicleId() != null && t.vehicleId().equals(e.vehicleId()) || t.terminalId() != null
                && t.terminalId().equals(e.terminalId())), limit);
        return ToolResult.data(new Result(r.from(), r.to(), page.getTotalElements(), items, platform),
                Messages.get("ai.tool.alarms.summary").formatted(page.getTotalElements(), platform.size()));
    }
}

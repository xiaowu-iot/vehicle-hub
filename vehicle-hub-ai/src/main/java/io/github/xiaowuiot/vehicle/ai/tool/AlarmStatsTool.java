package io.github.xiaowuiot.vehicle.ai.tool;

import io.github.xiaowuiot.vehicle.ai.agent.AgentTool;
import io.github.xiaowuiot.vehicle.ai.agent.Schemas;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.platform.alarm.AlarmService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * 报警统计：按车辆、类型、级别、处置状态或天汇总报警数（含主动安全），数据库分组算好。
 * 「哪些车报警最多」「各类报警多少」这类问题一次查完，不让模型翻明细自己数（明细会被截断，数也数不准）。
 * 按车辆汇总时，排在前面的几辆车顺带给出各自最多的报警类型。
 */
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class AlarmStatsTool implements AgentTool {

    /** 按车辆汇总时，前几辆车附带类型分布 */
    static final int BREAKDOWN_VEHICLES = 5;
    /** 每辆车附带的类型数 */
    static final int BREAKDOWN_TYPES = 3;

    private static final JsonNode SCHEMA = VehicleLocator.targetParams(Schemas.object())
            .enumeration("groupBy", "汇总方式：VEHICLE 按车辆 / TYPE 按报警类型 / LEVEL 按级别 / HANDLE_STATUS 按处置状态 / DAY 按天，默认 VEHICLE",
                    "VEHICLE", "TYPE", "LEVEL", "HANDLE_STATUS", "DAY")
            .string("from", "开始" + TimeArgs.HINT + "，默认今天 0 点", 32)
            .string("to", "结束" + TimeArgs.HINT + "，默认现在", 32)
            .integer("top", "列出前几项，默认 10", 1, 50)
            .build();

    private final VehicleLocator locator;
    private final AlarmService alarms;
    private final ZoneId zone;
    private final Clock clock;

    /** @param topTypes 按车辆汇总时这辆车最多的几类报警；其他汇总方式为空 */
    public record Item(String name, long count, List<AlarmService.StatItem> topTypes) {
    }

    /**
     * @param total     时间范围内报警总数
     * @param active    还没结束的
     * @param unhandled 还没处置的
     * @param groups    参与汇总的分组数（items 只列前 top 项）
     */
    public record Result(Instant from, Instant to, String groupBy, long total, long active, long unhandled, int groups,
                         List<Item> items) {
    }

    @Override
    public String name() {
        return "alarm_stats";
    }

    @Override
    public String description() {
        return "报警统计：按车辆、报警类型、级别、处置状态或天汇总时间范围内的报警数（含主动安全报警），"
                + "给出总数、未结束数、未处置数和排名；按车辆汇总时附带每辆车最多的报警类型。"
                + "回答「哪些车报警最多」「各类报警各多少」这类问题用它，不要逐条查明细自己数。默认统计今天。";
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
        Instant now = clock.instant();
        Duration sinceMidnight = Duration.between(now.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant(), now);
        TimeArgs.Range r = TimeArgs.range(args, zone, now, sinceMidnight.isZero() ? Duration.ofMinutes(1) : sinceMidnight,
                Duration.ofDays(31));
        boolean targeted = args.hasNonNull("vehicleId") || args.hasNonNull("plateNo") || args.hasNonNull("terminalId");
        VehicleLocator.Target t = targeted ? locator.locate(args) : null;
        AlarmService.GroupBy by = AlarmService.GroupBy.valueOf(args.path("groupBy").asString("VEHICLE"));
        int top = args.path("top").asInt(10);

        AlarmService.AlarmStats stats = alarms.stats(query(t == null ? null : t.vehicleId(),
                t == null ? null : t.terminalId(), r), by);
        List<AlarmService.StatItem> head = stats.items().stream().limit(top).toList();
        List<Item> items = new ArrayList<>(head.size());
        for (int i = 0; i < head.size(); i++) {
            AlarmService.StatItem s = head.get(i);
            List<AlarmService.StatItem> types = List.of();
            if (by == AlarmService.GroupBy.VEHICLE && i < BREAKDOWN_VEHICLES && s.key() != null) {
                types = alarms.stats(query(Long.valueOf(s.key()), null, r), AlarmService.GroupBy.TYPE).items().stream()
                        .limit(BREAKDOWN_TYPES).map(x -> new AlarmService.StatItem(null, x.label(), x.count())).toList();
            }
            items.add(new Item(s.label(), s.count(), types));
        }
        Result result = new Result(r.from(), r.to(), by.name(), stats.total(), stats.active(), stats.unhandled(),
                stats.items().size(), items);
        return ToolResult.data(result, Messages.get("ai.tool.alarmStats.summary")
                .formatted(stats.total(), stats.unhandled(), stats.items().size()));
    }

    private static AlarmService.AlarmQuery query(Long vehicleId, String terminalId, TimeArgs.Range r) {
        return new AlarmService.AlarmQuery(vehicleId, terminalId, null, null, null, null, null, null, null,
                r.from(), r.to(), null);
    }
}

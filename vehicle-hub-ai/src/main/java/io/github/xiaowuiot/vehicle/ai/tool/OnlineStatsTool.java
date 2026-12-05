package io.github.xiaowuiot.vehicle.ai.tool;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.agent.AgentTool;
import io.github.xiaowuiot.vehicle.ai.agent.Schemas;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.monitor.MonitorService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 在线统计：总数、在线、离线、行驶、停车、报警中、从未上线，在线率由平台算好。
 */
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class OnlineStatsTool implements AgentTool {

    private static final JsonNode SCHEMA = Schemas.object()
            .integer("orgId", "只统计某个组织（含下级），不填表示当前用户能看到的全部", 1, Long.MAX_VALUE).build();

    private final MonitorService monitor;

    /**
     * @param onlineRate 在线率，百分比，保留 1 位小数
     */
    public record Stats(int total, int online, int offline, int driving, int parked, int alarming, int neverOnline,
                        double onlineRate) {
    }

    @Override
    public String name() {
        return "online_stats";
    }

    @Override
    public String description() {
        return "统计车辆数量和在线情况：总数、在线、离线、行驶、停车、报警中、从未上线，以及在线率（百分比）。";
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
        return "monitor:view";
    }

    @Override
    public ToolResult invoke(JsonNode args, ToolContext ctx) {
        MonitorService.Summary s = monitor.summary(args.hasNonNull("orgId") ? args.get("orgId").asLong() : null);
        double rate = s.total() == 0 ? 0 : Math.round(s.online() * 1000.0 / s.total()) / 10.0;
        return ToolResult.data(new Stats(s.total(), s.online(), s.offline(), s.driving(), s.parked(), s.alarming(),
                s.neverOnline(), rate), Messages.get("ai.tool.online.summary").formatted(s.total(), s.online(), rate));
    }
}

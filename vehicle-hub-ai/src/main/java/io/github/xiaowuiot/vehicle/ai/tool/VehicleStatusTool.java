package io.github.xiaowuiot.vehicle.ai.tool;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.agent.AgentTool;
import io.github.xiaowuiot.vehicle.ai.agent.Schemas;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.geo.CoordinateSystem;
import io.github.xiaowuiot.vehicle.platform.monitor.MonitorService;
import io.github.xiaowuiot.vehicle.platform.shadow.DeviceShadow;
import io.github.xiaowuiot.vehicle.platform.shadow.ShadowService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 一辆车的当前状态：在线、位置、速度、ACC、报警位、驾驶员、各终端的扩展数据。
 */
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class VehicleStatusTool implements AgentTool {

    private static final JsonNode SCHEMA = VehicleLocator.targetParams(Schemas.object()).build();

    private final VehicleLocator locator;
    private final MonitorService monitor;
    private final ShadowService shadows;

    @Override
    public String name() {
        return "get_vehicle_status";
    }

    @Override
    public String description() {
        return "查一辆车（vehicleId / plateNo / terminalId 三选一）的当前状态：是否在线、最后位置（WGS84）、速度、ACC、"
                + "报警标志位、最近的主动安全报警、当前驾驶员、上下线时间。";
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
        VehicleLocator.Target t = locator.locate(args);
        if (t.vehicleId() != null) {
            MonitorService.VehicleDetailView d = monitor.detail(t.vehicleId(), CoordinateSystem.WGS84);
            return ToolResult.data(d, Messages.get("ai.tool.status.line", t.display(), String.valueOf(d.status().status())));
        }
        // 没绑车的终端：直接看影子
        DeviceShadow s = shadows.get(t.terminalId()).orElse(null);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("terminalId", t.terminalId());
        out.put("boundVehicle", false);
        out.put("online", s != null && s.online());
        if (s != null) {
            out.put("activeAt", s.activeAt());
            out.put("onlineChangedAt", s.onlineChangedAt());
            out.put("position", s.position());
        }
        return ToolResult.data(out, Messages.get("ai.tool.status.unbound", t.terminalId(), Messages.get(s != null && s.online() ? "ai.tool.status.online" : "ai.tool.status.offline")));
    }
}

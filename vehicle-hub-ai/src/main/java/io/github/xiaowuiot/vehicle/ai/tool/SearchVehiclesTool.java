package io.github.xiaowuiot.vehicle.ai.tool;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.agent.AgentTool;
import io.github.xiaowuiot.vehicle.ai.agent.Schemas;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolResult;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.geo.CoordinateSystem;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.github.xiaowuiot.vehicle.platform.monitor.MonitorService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;

/**
 * 搜车辆：按车牌 / VIN 关键字、状态筛选，返回状态摘要。数据来自监控的内存索引，不查库。
 */
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class SearchVehiclesTool implements AgentTool {

    private static final JsonNode SCHEMA = Schemas.object()
            .string("keyword", "车牌或 VIN 的一部分，不填表示全部", 32)
            .enumeration("status", "按状态筛选：DRIVING 行驶 / PARKED 停车 / OFFLINE 离线 / NEVER 从未上线",
                    "DRIVING", "PARKED", "OFFLINE", "NEVER")
            .bool("alarm", "只看报警中的车")
            .integer("limit", "最多返回几辆，默认 20", 1, 50)
            .build();

    private final MonitorService monitor;

    public record VehicleBrief(long vehicleId, String plateNo, String terminalId, String status, boolean alarming,
                               Double speed, Double lng, Double lat, Instant gpsTime, Instant onlineChangedAt) {
    }

    @Override
    public String name() {
        return "search_vehicles";
    }

    @Override
    public String description() {
        return "按车牌 / VIN 关键字和状态搜索车辆，返回匹配总数和每辆车的当前状态（在线、速度、位置 WGS84、定位时间）。";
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
        MonitorService.Status status = args.hasNonNull("status") ? MonitorService.Status.valueOf(args.get("status").asString()) : null;
        Boolean alarm = args.hasNonNull("alarm") ? args.get("alarm").asBoolean() : null;
        int limit = args.path("limit").asInt(20);
        PageResult<MonitorService.VehicleStatusView> page = monitor.list(new MonitorService.MonitorQuery(null,
                args.path("keyword").asString(null), null, status, alarm, CoordinateSystem.WGS84), PageQuery.of(1, limit));
        List<VehicleBrief> items = page.items().stream().map(v -> new VehicleBrief(v.vehicleId(), v.plateNo(), v.terminalId(),
                v.status().name(), v.alarming(), v.speed(), v.lng(), v.lat(), v.gpsTime(), v.onlineChangedAt())).toList();
        return ToolResult.data(new Result(page.total(), items.size(), items), Messages.get("ai.tool.search.summary").formatted(page.total()));
    }

    /**
     * @param total    匹配的车辆总数
     * @param returned 本次返回的条数
     */
    public record Result(long total, int returned, List<VehicleBrief> items) {
    }
}

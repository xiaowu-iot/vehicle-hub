package io.github.xiaowuiot.vehicle.ai.tool;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.agent.AgentTool;
import io.github.xiaowuiot.vehicle.ai.agent.Schemas;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolResult;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.geo.CoordinateSystem;
import io.github.xiaowuiot.vehicle.platform.track.TrackService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

/**
 * 轨迹摘要：里程、时长、速度、停留点。只给统计结果，不把成千上万个点塞给模型。
 */
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class TrackSummaryTool implements AgentTool {

    private static final int MAX_STOPS = 20;
    private static final JsonNode SCHEMA = VehicleLocator.targetParams(Schemas.object())
            .string("from", "开始" + TimeArgs.HINT + "，默认 24 小时前", 32)
            .string("to", "结束" + TimeArgs.HINT + "，默认现在", 32)
            .build();

    private final VehicleLocator locator;
    private final TrackService tracks;
    private final ZoneId zone;
    private final Clock clock;

    /**
     * @param distanceKm 按定位点累加的里程（已过滤漂移点）
     * @param meterKm    终端里程表差值，终端上报了里程时更准
     * @param stopCount  停留次数（全部），stops 只列前 20 个
     */
    public record Summary(String vehicle, Instant from, Instant to, int pointCount, int driftCount, double distanceKm,
                          Double meterKm, double maxSpeed, double avgSpeed, long durationSeconds, int stopCount,
                          List<TrackService.StopView> stops, boolean truncated) {
    }

    @Override
    public String name() {
        return "track_summary";
    }

    @Override
    public String description() {
        return "统计一辆车在时间范围内的轨迹：里程（km）、行驶时长、最高 / 平均速度、漂移点数、停留点列表（开始、结束、时长、位置、ACC）。"
                + "时间范围最长 31 天。";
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
        return "track:view";
    }

    @Override
    public ToolResult invoke(JsonNode args, ToolContext ctx) {
        VehicleLocator.Target t = locator.locate(args);
        if (t.vehicleId() == null) {
            throw BizException.badRequest(Messages.get("ai.tool.track.noVehicle", t.terminalId()));
        }
        TimeArgs.Range r = TimeArgs.range(args, zone, clock.instant(), Duration.ofHours(24), Duration.ofDays(31));
        TrackService.TrackResult res = tracks.query(t.vehicleId(), r.from(), r.to(), null, true, CoordinateSystem.WGS84);
        TrackService.Stats s = res.stats();
        Summary summary = new Summary(t.display(), r.from(), r.to(), s.pointCount(), s.driftCount(), s.distanceKm(),
                s.meterKm(), s.maxSpeed(), s.avgSpeed(), s.durationSeconds(), res.stops().size(),
                res.stops().stream().limit(MAX_STOPS).toList(), res.truncated());
        return ToolResult.data(summary, Messages.get("ai.tool.track.summary").formatted(t.display(), s.distanceKm(), res.stops().size()));
    }
}

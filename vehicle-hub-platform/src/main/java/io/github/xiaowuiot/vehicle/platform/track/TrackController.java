package io.github.xiaowuiot.vehicle.platform.track;

import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.geo.CoordinateSystem;
import io.github.xiaowuiot.vehicle.platform.tabular.TabularExport;
import io.github.xiaowuiot.vehicle.platform.tabular.TabularFormat;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

@Tag(name = "轨迹")
@RestController
@RequestMapping("/api/v1/tracks")
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class TrackController {

    private final TrackService service;
    private final ZoneId zone;

    @Operation(summary = "轨迹回放", description = "返回点、停留点和统计（里程、最高速度、时长）。时间为 ISO-8601，如 2026-12-01T00:00:00Z")
    @PreAuthorize("hasAuthority('track:view')")
    @GetMapping
    public ApiResponse<TrackService.TrackResult> query(
            @RequestParam long vehicleId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @Parameter(description = "抽稀容差（米），不传不抽稀；地图回放一般 5~20")
            @RequestParam(required = false) @Min(0) @Max(1000) Double simplify,
            @Parameter(description = "过滤漂移点，默认开启")
            @RequestParam(defaultValue = "true") boolean filterDrift,
            @Parameter(description = "返回坐标系：WGS84（默认）/ GCJ02（高德、腾讯）/ BD09（百度）")
            @RequestParam(required = false) CoordinateSystem coord) {
        return ApiResponse.ok(service.query(vehicleId, from, to, simplify, filterDrift, coord));
    }

    @Operation(summary = "停留点", description = "速度低于阈值且持续超过 minMinutes 分钟（默认 3 分钟）")
    @PreAuthorize("hasAuthority('track:view')")
    @GetMapping("/stops")
    public ApiResponse<List<TrackService.StopView>> stops(
            @RequestParam long vehicleId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) @Min(1) @Max(1440) Integer minMinutes,
            @RequestParam(required = false) CoordinateSystem coord) {
        return ApiResponse.ok(service.stops(vehicleId, from, to,
                minMinutes == null ? null : Duration.ofMinutes(minMinutes), coord));
    }

    @Operation(summary = "历史数据", description = "一辆车一段时间内每个定位点的全部字段：轨迹字段和附加信息（油量、记录仪速度、信号、卫星数、"
            + "其余附加信息），不过滤漂移、不抽稀；extraKeys 是这段时间出现过的附加信息的键")
    @PreAuthorize("hasAuthority('track:view')")
    @GetMapping("/history")
    public ApiResponse<TrackService.HistoryResult> history(
            @RequestParam long vehicleId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) CoordinateSystem coord) {
        return ApiResponse.ok(service.history(vehicleId, from, to, coord));
    }

    @Operation(summary = "导出历史数据", description = "条件同历史数据；format=xlsx（默认）或 csv，附加信息每个键一列")
    @PreAuthorize("hasAuthority('track:view')")
    @GetMapping("/history/export")
    public ResponseEntity<StreamingResponseBody> exportHistory(
            @RequestParam long vehicleId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) CoordinateSystem coord,
            @RequestParam(required = false) String format) {
        TabularExport.Plan<TrackService.HistoryRow> plan = service.historyExport(vehicleId, from, to, coord);
        return TabularExport.response("history", TabularFormat.of(format), zone, plan.columns(), plan.source());
    }
}

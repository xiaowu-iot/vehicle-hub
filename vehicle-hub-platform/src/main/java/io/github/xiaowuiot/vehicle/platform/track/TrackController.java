package io.github.xiaowuiot.vehicle.platform.track;

import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.geo.CoordinateSystem;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

@Tag(name = "轨迹")
@RestController
@RequestMapping("/api/v1/tracks")
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class TrackController {

    private final TrackService service;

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
}

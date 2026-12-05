package io.github.xiaowuiot.vehicle.platform.report;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.geo.CoordinateSystem;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.platform.alarm.AlarmService;
import io.github.xiaowuiot.vehicle.platform.audit.Audited;
import io.github.xiaowuiot.vehicle.platform.common.DataScope;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.github.xiaowuiot.vehicle.platform.security.DataScopeResolver;
import io.github.xiaowuiot.vehicle.platform.tabular.TabularExport;
import io.github.xiaowuiot.vehicle.platform.tabular.TabularFormat;
import io.github.xiaowuiot.vehicle.platform.track.TrackService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.function.Consumer;

@Tag(name = "统计报表")
@RestController
@RequestMapping("/api/v1")
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class ReportController {

    private final ReportService reports;
    private final DailyStatService dailyStats;
    private final AlarmService alarms;
    private final TrackService tracks;
    private final DataScopeResolver scopes;
    private final AccessGuard guard;
    private final ZoneId zone;

    /** @param date 要补算的日期；vehicleId 为空表示全部车辆 */
    public record RecomputeRequest(@NotNull LocalDate date, Long vehicleId) {
    }

    public record OnlineReport(List<ReportService.DayOnline> daily, PageResult<ReportService.VehicleSummary> vehicles) {
    }

    @Operation(summary = "里程报表（按车汇总）", description = "from / to 为日期 yyyy-MM-dd（含两端，默认最近 7 天），数据来自日统计；按里程倒序")
    @PreAuthorize("hasAuthority('report:view')")
    @GetMapping("/reports/mileage")
    public ApiResponse<PageResult<ReportService.VehicleSummary>> mileage(ReportService.ReportQuery query,
                                                                          PageQuery page) {
        return ApiResponse.ok(reports.summary(query, page));
    }

    @Operation(summary = "导出里程报表", description = "format=xlsx（默认）或 csv")
    @PreAuthorize("hasAuthority('report:view')")
    @GetMapping("/reports/mileage/export")
    public ResponseEntity<StreamingResponseBody> exportMileage(ReportService.ReportQuery query,
                                                               @RequestParam(required = false) String format) {
        List<ReportService.VehicleSummary> rows = reports.summaryAll(query, scopes.current());
        return TabularExport.response("mileage", TabularFormat.of(format), zone, ReportService.summaryColumns(),
                rows::forEach);
    }

    @Operation(summary = "在线率", description = "daily：车队每天在线车辆数 / 车辆总数；vehicles：每辆车在线时长占比")
    @PreAuthorize("hasAuthority('report:view')")
    @GetMapping("/reports/online")
    public ApiResponse<OnlineReport> online(ReportService.ReportQuery query, PageQuery page) {
        return ApiResponse.ok(new OnlineReport(reports.dailyOnline(query), reports.summary(query, page)));
    }

    @Operation(summary = "导出在线率（按车）")
    @PreAuthorize("hasAuthority('report:view')")
    @GetMapping("/reports/online/export")
    public ResponseEntity<StreamingResponseBody> exportOnline(ReportService.ReportQuery query,
                                                              @RequestParam(required = false) String format) {
        return exportMileage(query, format);
    }

    @Operation(summary = "报警统计", description = "条件同报警列表；groupBy=TYPE / LEVEL / VEHICLE / DAY / SOURCE / HANDLE_STATUS")
    @PreAuthorize("hasAuthority('report:view')")
    @GetMapping("/reports/alarms")
    public ApiResponse<AlarmService.AlarmStats> alarmStats(AlarmService.AlarmQuery query,
                                                           @RequestParam(required = false) AlarmService.GroupBy groupBy) {
        return ApiResponse.ok(alarms.stats(query, groupBy));
    }

    @Operation(summary = "导出报警统计（按车 × 类型）", description = "from / to 为日期")
    @PreAuthorize("hasAuthority('report:view')")
    @GetMapping("/reports/alarms/export")
    public ResponseEntity<StreamingResponseBody> exportAlarms(ReportService.ReportQuery query,
                                                              @RequestParam(required = false) String format) {
        List<ReportService.AlarmCount> rows = reports.alarmCounts(query, scopes.current());
        return TabularExport.response("alarm-stats", TabularFormat.of(format), zone, ReportService.alarmCountColumns(),
                rows::forEach);
    }

    @Operation(summary = "停车明细", description = "单车，时间为 ISO-8601，最长 31 天；minMinutes 默认 3")
    @PreAuthorize("hasAuthority('report:view')")
    @GetMapping("/reports/stops")
    public ApiResponse<List<TrackService.StopView>> stops(
            @RequestParam long vehicleId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) @Min(1) @Max(1440) Integer minMinutes,
            @RequestParam(required = false) CoordinateSystem coord) {
        return ApiResponse.ok(tracks.stops(vehicleId, from, to,
                minMinutes == null ? null : Duration.ofMinutes(minMinutes), coord));
    }

    @Operation(summary = "导出停车明细")
    @PreAuthorize("hasAuthority('report:view')")
    @GetMapping("/reports/stops/export")
    public ResponseEntity<StreamingResponseBody> exportStops(
            @RequestParam long vehicleId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) @Min(1) @Max(1440) Integer minMinutes,
            @RequestParam(required = false) String format) {
        List<TrackService.StopView> rows = tracks.stops(vehicleId, from, to,
                minMinutes == null ? null : Duration.ofMinutes(minMinutes), null);
        List<TabularExport.Column<TrackService.StopView>> columns = List.of(
                TabularExport.column("platform.col.startTime", TrackService.StopView::start),
                TabularExport.column("platform.col.endTime", TrackService.StopView::end),
                TabularExport.column("platform.col.durationMin", s -> s.seconds() / 60),
                TabularExport.column("platform.col.longitude", TrackService.StopView::lng),
                TabularExport.column("platform.col.latitude", TrackService.StopView::lat),
                TabularExport.column("ACC", s -> Messages.get(s.accOn() ? "platform.report.accOn" : "platform.report.accOff")));
        Consumer<Consumer<TrackService.StopView>> source = rows::forEach;
        return TabularExport.response("stops-" + vehicleId, TabularFormat.of(format), zone, columns, source);
    }

    @Operation(summary = "车辆日报", description = "每车每天一行（日统计），按日期倒序")
    @PreAuthorize("hasAuthority('report:view')")
    @GetMapping("/reports/daily")
    public ApiResponse<PageResult<ReportService.DailyRow>> daily(ReportService.ReportQuery query, PageQuery page) {
        return ApiResponse.ok(reports.daily(query, page));
    }

    @Operation(summary = "导出车辆日报", description = "流式输出")
    @PreAuthorize("hasAuthority('report:view')")
    @GetMapping("/reports/daily/export")
    public ResponseEntity<StreamingResponseBody> exportDaily(ReportService.ReportQuery query,
                                                             @RequestParam(required = false) String format) {
        DataScope scope = scopes.current();
        return TabularExport.response("daily", TabularFormat.of(format), zone, ReportService.dailyColumns(),
                reports.dailySource(query, scope));
    }

    @Operation(summary = "补算日统计", description = "后台计算某天（全部车辆或指定车辆），立即返回；正在计算时返回 409")
    @PreAuthorize("hasAuthority('report:view') and hasAuthority('setting:manage')")
    @Audited(module = "report", action = "补算日统计", target = "#req.date() + ' ' + #req.vehicleId()")
    @PostMapping("/reports/daily/recompute")
    public ApiResponse<Void> recompute(@RequestBody @Valid RecomputeRequest req) {
        if (req.vehicleId() != null) {
            guard.checkVehicle(req.vehicleId());
        }
        if (!dailyStats.recomputeAsync(req.date(), req.vehicleId())) {
            throw new BizException(CommonError.CONFLICT, Messages.get("platform.report.computing"));
        }
        return ApiResponse.ok();
    }

    @Operation(summary = "首页趋势", description = "最近 days 天（默认 7，最多 90）每天的里程、行驶时长、在线车辆数（来自日统计）和报警数（实时）")
    @PreAuthorize("hasAuthority('monitor:view')")
    @GetMapping("/dashboard/trends")
    public ApiResponse<List<ReportService.TrendPoint>> trends(@RequestParam(defaultValue = "7") int days) {
        return ApiResponse.ok(reports.trends(days));
    }
}

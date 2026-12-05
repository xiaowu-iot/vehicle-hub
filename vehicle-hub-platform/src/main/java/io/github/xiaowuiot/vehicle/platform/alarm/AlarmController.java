package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.geo.CoordinateSystem;
import io.github.xiaowuiot.vehicle.platform.audit.Audited;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.github.xiaowuiot.vehicle.platform.security.DataScopeResolver;
import io.github.xiaowuiot.vehicle.platform.tabular.TabularExport;
import io.github.xiaowuiot.vehicle.platform.tabular.TabularFormat;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.time.ZoneId;
import java.util.List;

@Tag(name = "报警")
@RestController
@RequestMapping("/api/v1/alarms")
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class AlarmController {

    private final AlarmService service;
    private final DataScopeResolver scopes;
    private final ZoneId zone;

    @Operation(summary = "报警类型", description = "全部已知类型（编码、名称、来源、默认级别），筛选下拉框和通知策略用")
    @PreAuthorize("hasAuthority('alarm:view')")
    @GetMapping("/types")
    public ApiResponse<List<AlarmService.TypeView>> types() {
        return ApiResponse.ok(service.types());
    }

    @Operation(summary = "报警列表", description = "按开始时间倒序；types 逗号分隔；active=true 只看未结束")
    @PreAuthorize("hasAuthority('alarm:view')")
    @GetMapping
    public ApiResponse<PageResult<AlarmService.AlarmView>> page(AlarmService.AlarmQuery query, PageQuery page) {
        return ApiResponse.ok(service.page(query, page));
    }

    @Operation(summary = "报警统计", description = "条件同列表；groupBy=TYPE / LEVEL / VEHICLE（前 100）/ DAY（业务时区）/ SOURCE / HANDLE_STATUS")
    @PreAuthorize("hasAuthority('alarm:view')")
    @GetMapping("/stats")
    public ApiResponse<AlarmService.AlarmStats> stats(AlarmService.AlarmQuery query,
                                                      @RequestParam(required = false) AlarmService.GroupBy groupBy) {
        return ApiResponse.ok(service.stats(query, groupBy));
    }

    @Operation(summary = "导出报警", description = "条件同列表；format=xlsx（默认）或 csv，流式输出")
    @PreAuthorize("hasAuthority('alarm:view')")
    @GetMapping("/export")
    public ResponseEntity<StreamingResponseBody> export(AlarmService.AlarmQuery query,
                                                        @RequestParam(required = false) String format) {
        return TabularExport.response("alarms", TabularFormat.of(format), zone, service.exportColumns(),
                service.exportSource(query, scopes.current()));
    }

    @Operation(summary = "报警详情", description = "含处置记录、主动安全附件、报警前后的轨迹片段；coord 指定轨迹坐标系")
    @PreAuthorize("hasAuthority('alarm:view')")
    @GetMapping("/{id}")
    public ApiResponse<AlarmService.AlarmDetail> detail(@PathVariable long id,
                                                        @RequestParam(required = false) CoordinateSystem coord) {
        return ApiResponse.ok(service.detail(id, coord));
    }

    @Operation(summary = "处置报警", description = "confirmToTerminal=true 时同时给终端异步下发 0x8203（仅终端报警位产生的报警）")
    @PreAuthorize("hasAuthority('alarm:handle')")
    @Audited(module = "alarm", action = "处置报警", target = "#id + ' ' + #req.result()")
    @PostMapping("/{id}/handle")
    public ApiResponse<AlarmService.HandleResult> handle(@PathVariable long id,
                                                         @Valid @RequestBody AlarmService.HandleRequest req) {
        return ApiResponse.ok(service.handle(id, req));
    }

    @Operation(summary = "批量处置", description = "一次最多 500 条，逐条返回结果")
    @PreAuthorize("hasAuthority('alarm:handle')")
    @Audited(module = "alarm", action = "批量处置报警", target = "#req.ids().size() + ' 条 ' + #req.result()")
    @PostMapping("/handle")
    public ApiResponse<List<AlarmService.HandleResult>> handleBatch(
            @Valid @RequestBody AlarmService.BatchHandleRequest req) {
        return ApiResponse.ok(service.handleBatch(req));
    }
}

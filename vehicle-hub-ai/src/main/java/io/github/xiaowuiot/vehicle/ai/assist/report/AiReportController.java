package io.github.xiaowuiot.vehicle.ai.assist.report;

import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.audit.Audited;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * 安全日报。
 */
@Tag(name = "AI 安全日报")
@RestController
@RequestMapping("/api/v1/ai/reports")
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class AiReportController {

    private final DailyReportService service;

    @Operation(summary = "全平台日报列表（不受数据权限限制的用户可见，其他用户返回空）")
    @PreAuthorize("hasAuthority('ai:use') and hasAuthority('report:view')")
    @GetMapping
    public ApiResponse<PageResult<DailyReportService.ReportView>> list(PageQuery page) {
        return ApiResponse.ok(service.page(page));
    }

    @Operation(summary = "某天的日报（受数据权限限制的用户按自己的范围现算）")
    @PreAuthorize("hasAuthority('ai:use') and hasAuthority('report:view')")
    @GetMapping("/{day}")
    public ApiResponse<DailyReportService.ReportView> get(@PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day) {
        return ApiResponse.ok(service.get(day));
    }

    @Operation(summary = "生成（或重新生成）某天的全平台日报")
    @PreAuthorize("hasAuthority('ai:manage')")
    @Audited(module = "ai", action = "生成安全日报", target = "#day")
    @PostMapping("/generate")
    public ApiResponse<DailyReportService.ReportView> generate(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day) {
        return ApiResponse.ok(service.generate(day));
    }
}

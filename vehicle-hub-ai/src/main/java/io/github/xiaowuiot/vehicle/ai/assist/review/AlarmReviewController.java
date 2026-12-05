package io.github.xiaowuiot.vehicle.ai.assist.review;

import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/**
 * 主动安全报警复核结果。按数据权限过滤。
 */
@Tag(name = "AI 报警复核")
@RestController
@RequestMapping("/api/v1/ai/alarm-reviews")
@ConditionalOnHubRole(HubRole.PLATFORM)
@PreAuthorize("hasAuthority('ai:use') and hasAuthority('alarm:view')")
@RequiredArgsConstructor
public class AlarmReviewController {

    private final AlarmReviewService service;

    @Operation(summary = "复核结果列表")
    @GetMapping
    public ApiResponse<PageResult<AlarmReviewService.ReviewView>> list(AlarmReview.Verdict verdict, Boolean autoMarked,
                                                                       String terminalId, Instant from, Instant to,
                                                                       PageQuery page) {
        return ApiResponse.ok(service.page(verdict, autoMarked, terminalId, from, to, page));
    }

    @Operation(summary = "某条报警的复核结果（按报警标识号）")
    @GetMapping("/{alarmKey}")
    public ApiResponse<AlarmReviewService.ReviewView> get(@PathVariable String alarmKey) {
        return ApiResponse.ok(service.get(alarmKey));
    }

    @Operation(summary = "重新复核（同步调用看图模型）")
    @PostMapping("/{alarmKey}/rerun")
    public ApiResponse<AlarmReviewService.ReviewView> rerun(@PathVariable String alarmKey) {
        return ApiResponse.ok(service.rerun(alarmKey));
    }
}

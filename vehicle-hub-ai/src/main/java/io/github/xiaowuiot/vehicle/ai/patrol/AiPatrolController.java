package io.github.xiaowuiot.vehicle.ai.patrol;

import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.audit.Audited;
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

/**
 * 运维值守巡检结果。
 */
@Tag(name = "AI 运维值守")
@RestController
@RequestMapping("/api/v1/ai/patrols")
@ConditionalOnHubRole(HubRole.PLATFORM)
@PreAuthorize("hasAuthority('agent:manage')")
@RequiredArgsConstructor
public class AiPatrolController {

    private final PatrolService service;

    @Operation(summary = "巡检记录（onlyProblems=true 只看有问题的）")
    @GetMapping
    public ApiResponse<PageResult<PatrolService.PatrolView>> list(Boolean onlyProblems, PageQuery page) {
        return ApiResponse.ok(service.page(Boolean.TRUE.equals(onlyProblems), page));
    }

    @Operation(summary = "巡检详情")
    @GetMapping("/{id}")
    public ApiResponse<PatrolService.PatrolView> get(@PathVariable long id) {
        return ApiResponse.ok(service.get(id));
    }

    @Operation(summary = "立即巡检一次")
    @Audited(module = "ai", action = "手动运维巡检")
    @PostMapping("/run")
    public ApiResponse<PatrolService.PatrolView> run() {
        return ApiResponse.ok(service.runNow());
    }
}

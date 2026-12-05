package io.github.xiaowuiot.vehicle.platform.screen;

import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "监控大屏")
@RestController
@RequestMapping("/api/v1/screen")
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class ScreenController {

    private final ScreenService screen;

    @Operation(summary = "大屏统计", description = "车辆状态、今日里程和报警处置、报警级别和类型分布、24 小时报警曲线、今日里程排行")
    @PreAuthorize("hasAuthority('monitor:view')")
    @GetMapping("/stats")
    public ApiResponse<ScreenService.ScreenStats> stats() {
        return ApiResponse.ok(screen.stats());
    }
}

package io.github.xiaowuiot.vehicle.ai.screen;

import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 大屏的播报和报警处置建议。不放在 {@code /api/v1/ai} 下：AI 没启用时也要能用（模板播报、规则建议）。
 */
@Tag(name = "监控大屏")
@RestController
@RequestMapping("/api/v1/screen")
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class ScreenAiController {

    private final ScreenAiService service;

    @Operation(summary = "值班播报", description = "一段适合语音朗读的态势小结；配了对话模型由 AI 写，否则用模板")
    @PreAuthorize("hasAuthority('monitor:view')")
    @PostMapping("/briefing")
    public ApiResponse<ScreenAiService.Briefing> briefing() {
        return ApiResponse.ok(service.briefing());
    }

    @Operation(summary = "报警处置建议", description = "研判风险、建议处置结果和步骤、处置记录和给驾驶员的语音提醒；只给建议，不执行")
    @PreAuthorize("hasAuthority('alarm:handle')")
    @PostMapping("/alarms/{id}/advice")
    public ApiResponse<ScreenAiService.Advice> advice(@PathVariable long id) {
        return ApiResponse.ok(service.advice(id));
    }
}

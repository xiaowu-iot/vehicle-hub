package io.github.xiaowuiot.vehicle.ai.web;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.AiProperties;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolRegistry;
import io.github.xiaowuiot.vehicle.ai.agent.ToolSource;
import io.github.xiaowuiot.vehicle.ai.mcp.McpServer;
import io.github.xiaowuiot.vehicle.ai.model.ModelGateway;
import io.github.xiaowuiot.vehicle.ai.model.ModelRole;
import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * AI 功能状态：前端据此决定显示哪些入口。总开关关闭时也能访问（不经过 AiGate 拦截）。
 */
@Tag(name = "AI 状态")
@RestController
@RequestMapping("/api/v1/ai")
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class AiStatusController {

    private final AiProperties props;
    private final ModelGateway gateway;
    private final ToolRegistry registry;

    /**
     * @param chatReady   对话模型可用（平台助手、报文解读、诊断说明、日报、推送助手、查岗起草）
     * @param visionReady 看图模型可用（报警复核）
     * @param tools       当前用户在平台助手里能用的工具
     */
    public record Status(boolean enabled, boolean chatReady, boolean visionReady, boolean mcpEnabled, String mcpVersion,
                         boolean reviewEnabled, boolean patrolEnabled, List<ToolInfo> tools) {
    }

    public record ToolInfo(String name, String description, boolean readOnly, String permission) {
    }

    @Operation(summary = "AI 功能状态（登录即可）")
    @GetMapping("/status")
    public ApiResponse<Status> status() {
        boolean enabled = props.isEnabled();
        List<ToolInfo> tools = enabled ? registry.usable(ToolContext.current(ToolSource.AGENT, null, true)).stream()
                .map(t -> new ToolInfo(t.name(), Messages.getOrDefault("ai.tool." + t.name() + ".description", t.description()), t.readOnly(), t.permission())).toList() : List.of();
        return ApiResponse.ok(new Status(enabled, gateway.available(ModelRole.CHAT), gateway.available(ModelRole.VISION),
                enabled && props.getMcp().isEnabled(), McpServer.LATEST_VERSION, enabled && props.getReview().isEnabled(),
                enabled && props.getPatrol().isEnabled(), tools));
    }
}

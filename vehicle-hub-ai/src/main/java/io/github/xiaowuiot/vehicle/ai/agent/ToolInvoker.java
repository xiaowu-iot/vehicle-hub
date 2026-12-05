package io.github.xiaowuiot.vehicle.ai.agent;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.AiProperties;
import io.github.xiaowuiot.vehicle.ai.agent.action.ActionService;
import io.github.xiaowuiot.vehicle.ai.agent.action.ActionView;
import io.github.xiaowuiot.vehicle.ai.log.AiLogRecorder;
import io.github.xiaowuiot.vehicle.ai.log.AiToolLog;
import io.github.xiaowuiot.vehicle.ai.model.ToolCall;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.util.List;

/**
 * 工具调用的统一执行入口（Agent 和 MCP 共用）：查工具 → 只读 / 写权限 → 权限点 → 参数校验 → 执行 →
 * 写工具的提案落成待确认动作 → 记日志。工具抛的业务异常转成错误结果交还模型，让它换个办法，而不是整轮失败。
 */
@Slf4j
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class ToolInvoker implements ToolExecutor {

    private final ToolRegistry registry;
    private final ActionService actions;
    private final AccessGuard guard;
    private final AiLogRecorder logs;
    private final JsonMapper json;
    private final AiProperties props;
    private final Clock clock;

    @Override
    public Invocation execute(ToolCall call, ToolContext ctx) {
        long start = System.nanoTime();
        Invocation inv = call.valid() ? run(call.name(), call.arguments(), ctx, start)
                : error(call.name(), call.parseError(), start);
        record(call.name(), call.arguments(), ctx, inv);
        return inv;
    }

    public Invocation invoke(String tool, JsonNode args, ToolContext ctx) {
        return execute(new ToolCall("direct", tool, args == null ? json.createObjectNode() : args, null), ctx);
    }

    private Invocation run(String name, JsonNode args, ToolContext ctx, long start) {
        AgentTool tool = registry.find(name).orElse(null);
        if (tool == null || !tool.available()) {
            return error(name, Messages.get("ai.tool.notFound", name), start);
        }
        if (!tool.readOnly() && !ctx.allowWrite()) {
            return error(name, Messages.get("ai.tool.readOnlyIdentity"), start);
        }
        if (!guard.hasPermission(tool.permission())) {
            return error(name, Messages.get("ai.tool.noPermission", tool.permission()), start);
        }
        List<String> problems = SchemaValidator.validate(tool.inputSchema(), args);
        if (!problems.isEmpty()) {
            return error(name, Messages.get("ai.tool.badArgs", String.join(Messages.isChinese() ? "；" : "; ", problems)), start);
        }
        ToolResult result;
        try {
            result = tool.invoke(args, ctx);
        } catch (BizException e) {
            result = ToolResult.error(e.getMessage());
        } catch (RuntimeException e) {
            log.warn("工具 {} 执行出错，参数 {}", name, args, e);
            result = ToolResult.error(Messages.get("ai.tool.failed"));
        }
        long ms = (System.nanoTime() - start) / 1_000_000;
        return switch (result) {
            // 写工具只能交出待确认动作：「写操作必须人确认」由框架兜底，不指望每个工具自己守规矩
            case ToolResult.Data d when !tool.readOnly() -> error(name, Messages.get("ai.tool.writeNeedsConfirm"), start);
            case ToolResult.Data d -> new Invocation(name, Invocation.Outcome.DATA, truncate(json.writeValueAsString(d.value())),
                    d.summary(), d.value(), null, ms);
            case ToolResult.Proposal p -> {
                if (tool.readOnly()) {
                    yield error(name, Messages.get("ai.tool.readOnlyNoAction"), start);
                }
                ActionView action = actions.create(tool, p, ctx, null);
                yield new Invocation(name, Invocation.Outcome.ACTION, Messages.get("ai.tool.actionCreated").formatted(action.id(), p.title()),
                        Messages.get("ai.tool.pendingSummary", p.title()), null, action, ms);
            }
            case ToolResult.Error e -> new Invocation(name, Invocation.Outcome.ERROR, Messages.get("ai.tool.errorPrefix", e.message()), e.message(),
                    null, null, ms);
        };
    }

    private Invocation error(String name, String message, long start) {
        return new Invocation(name, Invocation.Outcome.ERROR, Messages.get("ai.tool.errorPrefix", message), message, null, null,
                (System.nanoTime() - start) / 1_000_000);
    }

    private String truncate(String text) {
        int max = props.getAgent().getToolResultMaxChars();
        return text.length() <= max ? text : text.substring(0, max) + Messages.get("ai.tool.truncated");
    }

    private void record(String tool, JsonNode args, ToolContext ctx, Invocation inv) {
        AiToolLog l = new AiToolLog();
        l.setSource(ctx.source().name());
        l.setConversationId(ctx.conversationId());
        l.setUserId(ctx.userId());
        l.setUsername(ctx.username());
        l.setTool(tool == null ? "?" : abbreviate(tool, 64));
        l.setArguments(args == null ? null : abbreviate(args.toString(), 2000));
        l.setOutcome(inv.outcome().name());
        l.setSummary(abbreviate(inv.summary(), 480));
        l.setDurationMs(inv.durationMs());
        l.setOccurredAt(clock.instant());
        logs.tool(l);
        log.debug("工具调用 {} [{}] {} 用户 {}：{}", tool, ctx.source(), inv.outcome(), ctx.username(), inv.summary());
    }

    private static String abbreviate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}

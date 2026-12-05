package io.github.xiaowuiot.vehicle.ai.tool;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.agent.ActionOutcome;
import io.github.xiaowuiot.vehicle.ai.agent.ConfirmableTool;
import io.github.xiaowuiot.vehicle.ai.agent.Schemas;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.integration.push.PushDtos;
import io.github.xiaowuiot.vehicle.integration.push.PushTargetService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * 写工具：暂停 / 恢复推送目标（运维值守发现目标持续失败时建议暂停）。只生成待确认动作。
 */
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class SetPushTargetEnabledTool implements ConfirmableTool {

    public static final String NAME = "set_push_target_enabled";

    private static final JsonNode SCHEMA = Schemas.object()
            .integer("targetId", "推送目标 ID", 1, Long.MAX_VALUE)
            .bool("enabled", "true 恢复，false 暂停")
            .string("reason", "原因", 200)
            .require("targetId", "enabled")
            .build();

    private final ObjectProvider<PushTargetService> targets;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String description() {
        return "暂停或恢复一个推送目标。暂停期间事件不再投递给它。只生成待确认动作，用户确认后才执行。";
    }

    @Override
    public JsonNode inputSchema() {
        return SCHEMA;
    }

    @Override
    public String permission() {
        return "push:manage";
    }

    @Override
    public boolean available() {
        return targets.getIfAvailable() != null;
    }

    @Override
    public ToolResult invoke(JsonNode args, ToolContext ctx) {
        long id = args.get("targetId").asLong();
        boolean enabled = args.get("enabled").asBoolean();
        PushDtos.TargetView target = targets.getObject().get(id);
        String reason = args.path("reason").asString("");
        return new ToolResult.Proposal(Messages.get(enabled ? "ai.tool.pushEnable.resume" : "ai.tool.pushEnable.pause", target.name()),
                reason.isBlank() ? null : reason,
                JsonNodeFactory.instance.objectNode().put("targetId", id).put("enabled", enabled).put("name", target.name()));
    }

    @Override
    public ActionOutcome perform(JsonNode payload, ToolContext ctx) {
        boolean enabled = payload.path("enabled").asBoolean();
        PushDtos.TargetView view = targets.getObject().setEnabled(payload.path("targetId").asLong(), enabled);
        return ActionOutcome.ok(Messages.get(enabled ? "ai.tool.pushEnable.resumed" : "ai.tool.pushEnable.paused", view.name()), view);
    }
}

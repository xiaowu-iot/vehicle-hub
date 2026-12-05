package io.github.xiaowuiot.vehicle.ai.tool;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.agent.ActionOutcome;
import io.github.xiaowuiot.vehicle.ai.agent.ConfirmableTool;
import io.github.xiaowuiot.vehicle.ai.agent.Schemas;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809AdminService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * 写工具：重连 809 上报链路（先停用再启用，链路重新登录）。只生成待确认动作。
 */
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class RestartJt809LinkTool implements ConfirmableTool {

    public static final String NAME = "restart_jt809_link";

    private static final JsonNode SCHEMA = Schemas.object()
            .integer("linkId", "809 上报链路 ID（用 jt809_link_status 查）", 1, Long.MAX_VALUE)
            .require("linkId")
            .build();

    private final ObjectProvider<Jt809AdminService> admin;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String description() {
        return "重连一条 809 上报链路：断开后重新登录上级平台。只生成待确认动作，用户确认后才执行。";
    }

    @Override
    public JsonNode inputSchema() {
        return SCHEMA;
    }

    @Override
    public String permission() {
        return "jt809:manage";
    }

    @Override
    public boolean available() {
        return admin.getIfAvailable() != null;
    }

    @Override
    public ToolResult invoke(JsonNode args, ToolContext ctx) {
        long id = args.get("linkId").asLong();
        Jt809AdminService.LinkView link = admin.getObject().link(id);
        return new ToolResult.Proposal(Messages.get("ai.tool.restart.title").formatted(link.name(), link.upperHost(), link.upperPort()),
                null, JsonNodeFactory.instance.objectNode().put("linkId", id).put("name", link.name()));
    }

    @Override
    public ActionOutcome perform(JsonNode payload, ToolContext ctx) {
        long id = payload.path("linkId").asLong();
        Jt809AdminService service = admin.getObject();
        service.setLinkEnabled(id, false);
        Jt809AdminService.LinkView view = service.setLinkEnabled(id, true);
        return ActionOutcome.ok(Messages.get("ai.tool.restart.done", view.name()), null);
    }
}

package io.github.xiaowuiot.vehicle.ai.tool;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.agent.ActionOutcome;
import io.github.xiaowuiot.vehicle.ai.agent.ConfirmableTool;
import io.github.xiaowuiot.vehicle.ai.agent.Schemas;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolResult;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.command.CommandService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * 写工具：让终端摄像头立即拍一张（0x8801），照片随后作为多媒体上传。只生成待确认动作。
 */
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class TakePhotoTool implements ConfirmableTool {

    private static final JsonNode SCHEMA = VehicleLocator.targetParams(Schemas.object())
            .integer("channel", "摄像头通道号，默认 1", 1, 64)
            .build();

    private final VehicleLocator locator;
    private final CommandService commands;

    @Override
    public String name() {
        return "take_photo";
    }

    @Override
    public String description() {
        return "让一辆车的终端摄像头立即拍一张照片并上传（照片稍后出现在多媒体记录里）。只生成待确认动作，用户确认后才下发。";
    }

    @Override
    public JsonNode inputSchema() {
        return SCHEMA;
    }

    @Override
    public String permission() {
        return "command:send";
    }

    @Override
    public ToolResult invoke(JsonNode args, ToolContext ctx) {
        VehicleLocator.Target t = locator.locateTerminal(args);
        int channel = args.path("channel").asInt(1);
        ObjectNode payload = JsonNodeFactory.instance.objectNode()
                .put("terminalId", t.terminalId()).put("display", t.display()).put("channel", channel);
        return new ToolResult.Proposal(Messages.get("ai.tool.photo.title").formatted(t.display(), channel), null, payload);
    }

    @Override
    public ActionOutcome perform(JsonNode payload, ToolContext ctx) {
        return CommandTools.send(commands, payload.path("terminalId").asString(),
                DeviceCommand.TakePhoto.once(payload.path("channel").asInt(1)));
    }
}

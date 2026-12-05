package io.github.xiaowuiot.vehicle.ai.tool;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.agent.ActionOutcome;
import io.github.xiaowuiot.vehicle.ai.agent.ConfirmableTool;
import io.github.xiaowuiot.vehicle.ai.agent.Schemas;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolResult;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.command.CommandService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 写工具：给车辆下发文本（0x8300，终端显示 / TTS 播读）。只生成待确认动作，确认时可以改文本。
 */
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class SendTextTool implements ConfirmableTool {

    static final int MAX_TEXT = 200;
    private static final JsonNode SCHEMA = VehicleLocator.targetParams(Schemas.object())
            .string("text", "下发的文本内容", MAX_TEXT)
            .bool("tts", "终端是否语音播读，默认是")
            .bool("emergency", "是否紧急消息，默认否")
            .require("text")
            .build();

    private final VehicleLocator locator;
    private final CommandService commands;

    @Override
    public String name() {
        return "send_text";
    }

    @Override
    public String description() {
        return "给一辆车的终端下发文本信息（屏幕显示，可语音播读）。只生成待确认动作，用户确认后才下发。";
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
    public Set<String> editableFields() {
        return new LinkedHashSet<>(List.of("text", "tts", "emergency"));
    }

    @Override
    public ToolResult invoke(JsonNode args, ToolContext ctx) {
        VehicleLocator.Target t = locator.locateTerminal(args);
        String text = args.get("text").asString().strip();
        ObjectNode payload = JsonNodeFactory.instance.objectNode()
                .put("terminalId", t.terminalId()).put("display", t.display()).put("text", text)
                .put("tts", args.path("tts").asBoolean(true)).put("emergency", args.path("emergency").asBoolean(false));
        if (t.vehicleId() != null) {
            payload.put("vehicleId", t.vehicleId());
        }
        return new ToolResult.Proposal(Messages.get("ai.tool.text.title").formatted(t.display(), text), null, payload);
    }

    @Override
    public ActionOutcome perform(JsonNode payload, ToolContext ctx) {
        String text = payload.path("text").asString("").strip();
        if (text.isEmpty() || text.length() > MAX_TEXT) {
            throw BizException.badRequest(Messages.get("ai.tool.text.range", String.valueOf(MAX_TEXT)));
        }
        int flags = DeviceCommand.SendText.DISPLAY
                | (payload.path("tts").asBoolean(true) ? DeviceCommand.SendText.TTS : 0)
                | (payload.path("emergency").asBoolean(false) ? DeviceCommand.SendText.EMERGENCY : 0);
        return CommandTools.send(commands, payload.path("terminalId").asString(), new DeviceCommand.SendText(flags, 1, text));
    }
}

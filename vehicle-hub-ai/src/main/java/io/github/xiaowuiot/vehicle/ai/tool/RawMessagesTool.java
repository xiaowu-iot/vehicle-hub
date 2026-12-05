package io.github.xiaowuiot.vehicle.ai.tool;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.agent.AgentTool;
import io.github.xiaowuiot.vehicle.ai.agent.Schemas;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.monitor.MonitorService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;

/**
 * 终端最近的原始报文（接入层内存里保留的最近若干条）。
 */
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class RawMessagesTool implements AgentTool {

    private static final int MAX_HEX = 400;
    private static final JsonNode SCHEMA = VehicleLocator.targetParams(Schemas.object())
            .integer("limit", "最多几条，默认 20", 1, 50).build();

    private final VehicleLocator locator;
    private final MonitorService monitor;

    /**
     * @param messageId 消息 ID 十六进制，解析失败为 -1
     * @param problem   切帧 / 校验发现的问题
     */
    public record Frame(Instant time, String direction, String protocol, String messageId, String hex, String problem) {
    }

    @Override
    public String name() {
        return "raw_messages";
    }

    @Override
    public String description() {
        return "取终端最近的原始报文（新的在前）：时间、方向（UP 终端到平台 / DOWN 平台到终端）、消息 ID、十六进制、校验问题。"
                + "排查接入问题时用。";
    }

    @Override
    public JsonNode inputSchema() {
        return SCHEMA;
    }

    @Override
    public boolean readOnly() {
        return true;
    }

    @Override
    public String permission() {
        return "monitor:view";
    }

    @Override
    public ToolResult invoke(JsonNode args, ToolContext ctx) {
        VehicleLocator.Target t = locator.locateTerminal(args);
        List<Frame> frames = monitor.raw(t.terminalId(), args.path("limit").asInt(20)).stream()
                .map(m -> new Frame(m.time(), m.direction().name(), m.protocol() == null ? null : m.protocol().name(),
                        m.messageId() < 0 ? "-1" : "0x%04X".formatted(m.messageId()),
                        m.hex() == null || m.hex().length() <= MAX_HEX ? m.hex() : m.hex().substring(0, MAX_HEX) + "…",
                        m.problem()))
                .toList();
        return ToolResult.data(frames, Messages.get("ai.tool.raw.summary").formatted(t.display(), frames.size()));
    }
}

package io.github.xiaowuiot.vehicle.ai.mcp;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.agent.AgentTool;
import io.github.xiaowuiot.vehicle.ai.agent.Invocation;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolInvoker;
import io.github.xiaowuiot.vehicle.ai.agent.ToolRegistry;
import io.github.xiaowuiot.vehicle.ai.agent.ToolSource;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Optional;

/**
 * MCP（Model Context Protocol）服务端的 JSON-RPC 2.0 方法分发，按协议版本 {@value #LATEST_VERSION} 实现，
 * 向下兼容 2025-06-18 和 2025-03-26（这三个版本在 initialize / tools/list / tools/call 上的报文一致）。
 * <p>
 * 支持：initialize、ping、tools/list、tools/call，以及客户端发来的通知（notifications/*，不回复）。
 * 工具直接复用 Agent 的工具（{@link ToolRegistry}），在密钥绑定用户的身份下执行；默认只开放只读工具，
 * 密钥允许写时，写工具也只生成待确认动作，要回到平台后台确认才执行。
 * <p>
 * 传输层（Streamable HTTP、认证、Origin 校验）在 {@link McpController}。
 */
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class McpServer {

    public static final String LATEST_VERSION = "2025-11-25";
    public static final List<String> SUPPORTED_VERSIONS = List.of(LATEST_VERSION, "2025-06-18", "2025-03-26");

    static final int PARSE_ERROR = -32700;
    static final int INVALID_REQUEST = -32600;
    static final int METHOD_NOT_FOUND = -32601;
    static final int INVALID_PARAMS = -32602;
    static final int INTERNAL_ERROR = -32603;

    private static final String INSTRUCTIONS = """
            vehicle-hub 车辆设备平台。可以查询车辆状态、轨迹统计、在线统计、报警（含 AI 复核结论）、终端原始报文、\
            接入诊断、数据推送和 809 链路状态。数据按密钥绑定用户的数据权限过滤。坐标为 WGS84，时间参数按平台时区。\
            会改变状态的工具只生成待确认动作，需要用户到平台后台确认后才执行。""";

    private final ToolRegistry registry;
    private final ToolInvoker invoker;
    private final JsonMapper json;

    /**
     * 处理一条 JSON-RPC 消息。
     *
     * @return 响应；通知和客户端发来的响应返回空
     */
    public Optional<JsonNode> handle(JsonNode message, McpKeyService.McpPrincipal principal, String username) {
        if (message == null || !message.isObject() || !"2.0".equals(message.path("jsonrpc").asString(""))) {
            return Optional.of(error(null, INVALID_REQUEST, Messages.get("ai.mcp.notJsonRpc")));
        }
        JsonNode id = message.get("id");
        if (!message.hasNonNull("method")) {
            // 客户端对服务端请求的响应：本服务端不发请求，直接忽略
            return Optional.empty();
        }
        String method = message.get("method").asString("");
        if (id == null || id.isNull()) {
            return Optional.empty();
        }
        JsonNode params = message.path("params");
        try {
            return Optional.of(switch (method) {
                case "initialize" -> result(id, initialize(params));
                case "ping" -> result(id, json.createObjectNode());
                case "tools/list" -> result(id, listTools(principal));
                case "tools/call" -> callTool(id, params, principal, username);
                default -> error(id, METHOD_NOT_FOUND, Messages.get("ai.mcp.badMethod", method));
            });
        } catch (RuntimeException e) {
            return Optional.of(error(id, INTERNAL_ERROR, Messages.get("ai.mcp.serverError")));
        }
    }

    /** 版本协商：客户端要的版本支持就用它，否则回最新版本，由客户端决定是否继续。 */
    static String negotiate(String requested) {
        return SUPPORTED_VERSIONS.contains(requested) ? requested : LATEST_VERSION;
    }

    private ObjectNode initialize(JsonNode params) {
        ObjectNode r = json.createObjectNode();
        r.put("protocolVersion", negotiate(params.path("protocolVersion").asString("")));
        r.putObject("capabilities").putObject("tools").put("listChanged", false);
        String version = McpServer.class.getPackage().getImplementationVersion();
        r.putObject("serverInfo").put("name", "vehicle-hub").put("title", "vehicle-hub 车辆设备平台")
                .put("version", version == null ? "dev" : version);
        r.put("instructions", INSTRUCTIONS);
        return r;
    }

    private ObjectNode listTools(McpKeyService.McpPrincipal principal) {
        ObjectNode r = json.createObjectNode();
        ArrayNode tools = r.putArray("tools");
        for (AgentTool t : registry.usable(context(principal, null))) {
            ObjectNode n = tools.addObject().put("name", t.name()).put("description", t.description());
            n.set("inputSchema", t.inputSchema());
            n.putObject("annotations").put("readOnlyHint", t.readOnly()).put("destructiveHint", false)
                    .put("openWorldHint", false);
        }
        return r;
    }

    private JsonNode callTool(JsonNode id, JsonNode params, McpKeyService.McpPrincipal principal, String username) {
        String name = params.path("name").asString("");
        AgentTool tool = registry.usable(context(principal, username)).stream().filter(t -> t.name().equals(name))
                .findFirst().orElse(null);
        if (tool == null) {
            return error(id, INVALID_PARAMS, Messages.get("ai.mcp.toolUnavailable", name));
        }
        JsonNode args = params.path("arguments");
        Invocation inv = invoker.invoke(name, args.isObject() ? args : json.createObjectNode(), context(principal, username));
        ObjectNode r = json.createObjectNode();
        ArrayNode content = r.putArray("content");
        switch (inv.outcome()) {
            case DATA -> {
                content.addObject().put("type", "text").put("text", inv.modelText());
                JsonNode tree = json.valueToTree(inv.data());
                if (tree != null && tree.isObject()) {
                    r.set("structuredContent", tree);
                } else if (tree != null && !tree.isNull()) {
                    r.putObject("structuredContent").set("result", tree);
                }
                r.put("isError", false);
            }
            case ACTION -> {
                content.addObject().put("type", "text").put("text", inv.modelText());
                r.put("isError", false);
            }
            case ERROR -> {
                content.addObject().put("type", "text").put("text", inv.summary());
                r.put("isError", true);
            }
        }
        return result(id, r);
    }

    private static ToolContext context(McpKeyService.McpPrincipal principal, String username) {
        return new ToolContext(ToolSource.MCP, principal.userId(), username, null, principal.allowWrite());
    }

    ObjectNode result(JsonNode id, JsonNode result) {
        ObjectNode r = json.createObjectNode().put("jsonrpc", "2.0");
        r.set("id", id);
        r.set("result", result);
        return r;
    }

    ObjectNode error(JsonNode id, int code, String message) {
        ObjectNode r = json.createObjectNode().put("jsonrpc", "2.0");
        r.set("id", id == null ? json.nullNode() : id);
        r.putObject("error").put("code", code).put("message", message);
        return r;
    }
}

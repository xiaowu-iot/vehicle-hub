package io.github.xiaowuiot.vehicle.ai;

import io.github.xiaowuiot.vehicle.AiTestApplication.FakeChatClient;
import io.github.xiaowuiot.vehicle.ai.AiProperties;
import io.github.xiaowuiot.vehicle.ai.agent.ActionOutcome;
import io.github.xiaowuiot.vehicle.ai.agent.AiSecurity;
import io.github.xiaowuiot.vehicle.ai.agent.ConfirmableTool;
import io.github.xiaowuiot.vehicle.ai.agent.Invocation;
import io.github.xiaowuiot.vehicle.ai.agent.Schemas;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolInvoker;
import io.github.xiaowuiot.vehicle.ai.agent.ToolRegistry;
import io.github.xiaowuiot.vehicle.ai.agent.ToolResult;
import io.github.xiaowuiot.vehicle.ai.agent.ToolSource;
import io.github.xiaowuiot.vehicle.ai.agent.action.ActionService;
import io.github.xiaowuiot.vehicle.ai.agent.action.ActionView;
import io.github.xiaowuiot.vehicle.ai.agent.action.PendingAction;
import io.github.xiaowuiot.vehicle.ai.log.AiLogRecorder;
import io.github.xiaowuiot.vehicle.ai.model.CallPurpose;
import io.github.xiaowuiot.vehicle.ai.setting.AiModelRepository;
import io.github.xiaowuiot.vehicle.ai.setting.ModelProfileService;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.platform.security.AuthPrincipal;
import io.github.xiaowuiot.vehicle.platform.security.PlatformAuthentication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 接口级流程：模型 key 只写不读、对话 SSE 与会话历史、写工具只生成待确认动作、确认时复核权限、MCP Server。
 */
class AiIntegrationTest extends AiIntegrationTestSupport {

    @Autowired
    ToolInvoker invoker;
    @Autowired
    ActionService actions;
    @Autowired
    AiModelRepository modelRepository;
    @Autowired
    ModelProfileService profiles;

    @Test
    void modelKeyIsEncryptedAndNeverReturned() throws Exception {
        String token = admin();
        JsonNode list = call(HttpMethod.GET, "/api/v1/ai/models", token, null, 200);
        JsonNode m = list.at("/data/0");
        assertThat(m.get("apiKey").asString()).isEqualTo("******");
        assertThat(m.get("apiKeyConfigured").asBoolean()).isTrue();
        assertThat(list.toString()).doesNotContain("sk-secret-123");
        long id = m.get("id").asLong();
        assertThat(modelRepository.findById(id).orElseThrow().getApiKey()).startsWith("enc:v1:");

        // 回传打码值表示不改 key
        call(HttpMethod.PUT, "/api/v1/ai/models/" + id, token, Map.of("name", "测试模型", "protocol", "OPENAI",
                "baseUrl", "http://127.0.0.1:9/v1", "apiKey", "******", "model", "fake-model", "useForChat", true,
                "useForVision", true), 200);
        assertThat(profiles.profile(id).apiKey()).isEqualTo("sk-secret-123");

        JsonNode status = call(HttpMethod.GET, "/api/v1/ai/status", token, null, 200);
        assertThat(status.at("/data/enabled").asBoolean()).isTrue();
        assertThat(status.at("/data/chatReady").asBoolean()).isTrue();
        assertThat(status.at("/data/mcpVersion").asString()).isEqualTo("2025-11-25");
    }

    @Test
    void chatStreamsToolCallsAndKeepsHistory() throws Exception {
        String token = admin();
        model.script.add(r -> FakeChatClient.toolCall("call_1", "online_stats", FakeChatClient.noArgs()));
        model.script.add(r -> FakeChatClient.text("当前在线 0 辆。"));

        MvcResult result = mvc.perform(post("/api/v1/ai/chat").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).accept(MediaType.TEXT_EVENT_STREAM)
                .content(json.writeValueAsString(Map.of("message", "现在有多少车在线？")))).andReturn();
        result.getAsyncResult(20_000);
        String sse = result.getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(sse).contains("event:start", "event:tool_call", "online_stats", "event:tool_result", "event:delta",
                "event:final", "当前在线 0 辆。", "event:done");
        // 第一次请求带了工具定义，用途是平台助手，用户消息前面带了时间上下文
        assertThat(model.requests.getFirst().purpose()).isEqualTo(CallPurpose.AGENT);
        assertThat(model.requests.getFirst().tools()).extracting(t -> t.name()).contains("online_stats", "send_text");
        assertThat(model.requests.get(1).messages()).hasSize(3);

        long conversationId = json.readTree(sse.lines().filter(l -> l.startsWith("data:") && l.contains("conversationId"))
                .findFirst().orElseThrow().substring(5)).get("conversationId").asLong();
        JsonNode history = call(HttpMethod.GET, "/api/v1/ai/conversations/" + conversationId + "/messages", token, null, 200);
        assertThat(history.get("data")).extracting(n -> n.get("role").asString())
                .containsExactly("USER", "ASSISTANT", "TOOL", "ASSISTANT");
        assertThat(history.at("/data/0/content").asString()).isEqualTo("现在有多少车在线？");
        JsonNode conversations = call(HttpMethod.GET, "/api/v1/ai/conversations", token, null, 200);
        assertThat(conversations.at("/data/total").asLong()).isGreaterThanOrEqualTo(1);

        // 开流之前的错误（别人的 / 不存在的会话）照常返回 JSON 错误，而不是半截 SSE
        MvcResult missing = mvc.perform(post("/api/v1/ai/chat").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("conversationId", 1, "message", "继续")))).andReturn();
        assertThat(missing.getResponse().getStatus()).isEqualTo(404);
        assertThat(missing.getResponse().getContentAsString(StandardCharsets.UTF_8)).contains(String.valueOf(AiError.CONVERSATION_NOT_FOUND.code()));
    }

    @Test
    void historyKeepsPendingActionOfWriteTool() throws Exception {
        String token = admin();
        Object[] car = vehicleWithTerminal(token);
        model.script.add(r -> FakeChatClient.toolCall("call_w", "send_text",
                JsonNodeFactory.instance.objectNode().put("terminalId", (String) car[1]).put("text", "请靠边停车")));
        model.script.add(r -> FakeChatClient.text("已生成下发文本的待确认动作，请在卡片上确认。"));

        MvcResult result = mvc.perform(post("/api/v1/ai/chat").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).accept(MediaType.TEXT_EVENT_STREAM)
                .content(json.writeValueAsString(Map.of("message", "给这辆车发条文本，让司机靠边停车")))).andReturn();
        result.getAsyncResult(20_000);
        String sse = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        long conversationId = json.readTree(sse.lines().filter(l -> l.startsWith("data:") && l.contains("conversationId"))
                .findFirst().orElseThrow().substring(5)).get("conversationId").asLong();

        // 重新打开会话：工具结果上带着动作 ID，前端据此还原确认卡片
        JsonNode history = call(HttpMethod.GET, "/api/v1/ai/conversations/" + conversationId + "/messages", token, null, 200);
        JsonNode tool = null;
        for (JsonNode m : history.get("data")) {
            if ("TOOL".equals(m.get("role").asString())) {
                tool = m;
            }
        }
        assertThat(tool).isNotNull();
        assertThat(tool.get("actionId").isNull()).isFalse();
        String actionId = tool.get("actionId").asString();
        JsonNode action = call(HttpMethod.GET, "/api/v1/ai/actions/" + actionId, token, null, 200);
        assertThat(action.at("/data/tool").asString()).isEqualTo("send_text");
        assertThat(action.at("/data/status").asString()).isEqualTo("PENDING");
        // 助手消息和只读工具的结果不挂动作
        assertThat(history.get("data")).filteredOn(m -> !"TOOL".equals(m.get("role").asString()))
                .allSatisfy(m -> assertThat(m.get("actionId") == null || m.get("actionId").isNull()).isTrue());
        assertThat(gateway.sent).isEmpty();
    }

    @Test
    void writeToolOnlyCreatesPendingActionAndConfirmRechecksPermission() throws Exception {
        String token = admin();
        Object[] car = vehicleWithTerminal(token);
        String terminalId = (String) car[1];

        // 写工具：只生成待确认动作，网关一次都没调
        Invocation inv = AiSecurity.runAs(adminAuth(), () -> invoker.invoke("send_text",
                JsonNodeFactory.instance.objectNode().put("terminalId", terminalId).put("text", "请靠边停车"),
                ToolContext.current(ToolSource.AGENT, null, true)));
        assertThat(inv.outcome()).isEqualTo(Invocation.Outcome.ACTION);
        assertThat(inv.modelText()).contains("还没有执行");
        ActionView action = inv.action();
        assertThat(action.status()).isEqualTo(PendingAction.Status.PENDING);
        assertThat(action.editableFields()).contains("text");
        assertThat(gateway.sent).isEmpty();

        // 同一个人，但角色已经被收回了 command:send：确认时复核不通过，动作不执行
        PlatformAuthentication revoked = new PlatformAuthentication(new AuthPrincipal(adminId(), "admin", "管理员", 1L,
                true, 0L), null, List.of(new SimpleGrantedAuthority("ai:use")));
        assertThatThrownBy(() -> AiSecurity.runAs(revoked, () -> actions.confirm(action.id(), null)))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getError()).isEqualTo(AiError.ACTION_FORBIDDEN));
        assertThat(gateway.sent).isEmpty();

        // 不能改不可编辑的字段
        JsonNode badEdit = JsonNodeFactory.instance.objectNode().put("terminalId", "13900000000");
        assertThatThrownBy(() -> AiSecurity.runAs(adminAuth(), () -> actions.confirm(action.id(), badEdit)))
                .isInstanceOf(BizException.class).hasMessageContaining("不能在确认时修改");

        // 有权限的确认（改了文本）：执行，下发的是改过的文本
        JsonNode result = call(HttpMethod.POST, "/api/v1/ai/actions/" + action.id() + "/confirm", token,
                Map.of("overrides", Map.of("text", "请减速慢行")), 200);
        assertThat(result.at("/data/status").asString()).isEqualTo("SUCCEEDED");
        assertThat(gateway.sent).singleElement().isInstanceOfSatisfying(DeviceCommand.SendText.class,
                c -> assertThat(c.text()).isEqualTo("请减速慢行"));

        // 不能重复确认
        call(HttpMethod.POST, "/api/v1/ai/actions/" + action.id() + "/confirm", token, null, 409);
        JsonNode list = call(HttpMethod.GET, "/api/v1/ai/actions?tool=send_text", token, null, 200);
        assertThat(list.at("/data/total").asLong()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void rejectedActionIsNeverExecuted() throws Exception {
        String token = admin();
        Object[] car = vehicleWithTerminal(token);
        Invocation inv = AiSecurity.runAs(adminAuth(), () -> invoker.invoke("take_photo",
                JsonNodeFactory.instance.objectNode().put("plateNo", (String) car[2]).put("channel", 2),
                ToolContext.current(ToolSource.AGENT, null, true)));
        assertThat(inv.outcome()).isEqualTo(Invocation.Outcome.ACTION);
        call(HttpMethod.POST, "/api/v1/ai/actions/" + inv.action().id() + "/reject", token, Map.of("reason", "不需要"), 200);
        call(HttpMethod.POST, "/api/v1/ai/actions/" + inv.action().id() + "/confirm", token, null, 409);
        assertThat(gateway.sent).isEmpty();
    }

    @Test
    void readOnlyContextCannotUseWriteTools() {
        Invocation inv = AiSecurity.runAs(adminAuth(), () -> invoker.invoke("send_text",
                JsonNodeFactory.instance.objectNode().put("terminalId", "13800000001").put("text", "x"),
                ToolContext.current(ToolSource.MCP, null, false)));
        assertThat(inv.outcome()).isEqualTo(Invocation.Outcome.ERROR);
        assertThat(inv.summary()).contains("只读");
        Invocation bad = AiSecurity.runAs(adminAuth(), () -> invoker.invoke("track_summary",
                JsonNodeFactory.instance.objectNode().put("vehicleId", "abc"), ToolContext.current(ToolSource.AGENT, null, true)));
        assertThat(bad.outcome()).isEqualTo(Invocation.Outcome.ERROR);
        assertThat(bad.summary()).contains("参数不正确");
    }

    // ======================= MCP =======================

    private JsonNode mcp(String key, Object body, int status) throws Exception {
        var req = post("/mcp").contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM)
                .content(json.writeValueAsString(body));
        if (key != null) {
            req.header(HttpHeaders.AUTHORIZATION, "Bearer " + key);
        }
        MvcResult r = mvc.perform(req).andReturn();
        String text = r.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(r.getResponse().getStatus()).as(text).isEqualTo(status);
        return text.isEmpty() ? json.createObjectNode() : json.readTree(text);
    }

    @Test
    void mcpServer() throws Exception {
        String token = admin();
        vehicleWithTerminal(token);
        JsonNode created = call(HttpMethod.POST, "/api/v1/ai/mcp-keys", token, Map.of("name", "Claude Desktop"), 200);
        String key = created.at("/data/key").asString();
        assertThat(key).startsWith("vhk_");
        JsonNode keys = call(HttpMethod.GET, "/api/v1/ai/mcp-keys", token, null, 200);
        assertThat(keys.toString()).doesNotContain(key);

        // 认证
        JsonNode unauthorized = mcp("vhk_wrong", Map.of("jsonrpc", "2.0", "id", 1, "method", "ping"), 401);
        assertThat(unauthorized.at("/error/code").asInt()).isEqualTo(-32001);
        mcp(null, Map.of("jsonrpc", "2.0", "id", 1, "method", "ping"), 401);

        // initialize：版本协商，返回会话 ID
        MvcResult init = mvc.perform(post("/mcp").contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + key)
                .content(json.writeValueAsString(Map.of("jsonrpc", "2.0", "id", 1, "method", "initialize",
                        "params", Map.of("protocolVersion", "2025-06-18", "capabilities", Map.of(),
                                "clientInfo", Map.of("name", "test-client", "version", "1.0")))))).andReturn();
        assertThat(init.getResponse().getStatus()).isEqualTo(200);
        assertThat(init.getResponse().getHeader("Mcp-Session-Id")).isNotBlank();
        JsonNode initBody = json.readTree(init.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(initBody.at("/result/protocolVersion").asString()).isEqualTo("2025-06-18");
        assertThat(initBody.at("/result/capabilities/tools").isObject()).isTrue();
        assertThat(initBody.at("/result/serverInfo/name").asString()).isEqualTo("vehicle-hub");
        JsonNode unknownVersion = mcp(key, Map.of("jsonrpc", "2.0", "id", 2, "method", "initialize",
                "params", Map.of("protocolVersion", "1999-01-01")), 200);
        assertThat(unknownVersion.at("/result/protocolVersion").asString()).isEqualTo("2025-11-25");

        // 通知不回复
        mcp(key, Map.of("jsonrpc", "2.0", "method", "notifications/initialized"), 202);

        // tools/list：默认只有只读工具
        JsonNode list = mcp(key, Map.of("jsonrpc", "2.0", "id", 3, "method", "tools/list"), 200);
        List<String> names = list.at("/result/tools").valueStream().map(t -> t.get("name").asString()).toList();
        assertThat(names).contains("search_vehicles", "online_stats", "diagnose_access").doesNotContain("send_text", "take_photo");
        assertThat(list.at("/result/tools/0/annotations/readOnlyHint").asBoolean()).isTrue();
        assertThat(list.at("/result/tools/0/inputSchema/type").asString()).isEqualTo("object");

        // tools/call：在绑定用户身份下执行
        JsonNode called = mcp(key, Map.of("jsonrpc", "2.0", "id", 4, "method", "tools/call",
                "params", Map.of("name", "online_stats", "arguments", Map.of())), 200);
        assertThat(called.at("/result/isError").asBoolean()).isFalse();
        assertThat(called.at("/result/content/0/type").asString()).isEqualTo("text");
        assertThat(called.at("/result/structuredContent/total").asInt()).isGreaterThanOrEqualTo(1);

        // 工具层面的错误：isError=true；写工具对只读密钥不可见：协议错误 -32602
        JsonNode toolError = mcp(key, Map.of("jsonrpc", "2.0", "id", 5, "method", "tools/call",
                "params", Map.of("name", "get_vehicle_status", "arguments", Map.of("plateNo", "不存在的车"))), 200);
        assertThat(toolError.at("/result/isError").asBoolean()).isTrue();
        JsonNode denied = mcp(key, Map.of("jsonrpc", "2.0", "id", 6, "method", "tools/call",
                "params", Map.of("name", "send_text", "arguments", Map.of("terminalId", "13800000000", "text", "x"))), 200);
        assertThat(denied.at("/error/code").asInt()).isEqualTo(-32602);
        assertThat(gateway.sent).isEmpty();

        JsonNode unknown = mcp(key, Map.of("jsonrpc", "2.0", "id", 7, "method", "resources/list"), 200);
        assertThat(unknown.at("/error/code").asInt()).isEqualTo(-32601);
        mcp(key, List.of(Map.of("jsonrpc", "2.0", "id", 8, "method", "ping")), 400);
        assertThat(mvc.perform(get("/mcp").header(HttpHeaders.AUTHORIZATION, "Bearer " + key)).andReturn()
                .getResponse().getStatus()).isEqualTo(405);

        // 停用后立即失效
        long keyId = created.at("/data/info/id").asLong();
        call(HttpMethod.POST, "/api/v1/ai/mcp-keys/" + keyId + "/disable", token, null, 200);
        mcp(key, Map.of("jsonrpc", "2.0", "id", 9, "method", "ping"), 401);
    }

    @Test
    void mcpWriteKeyOnlyProducesPendingActions() throws Exception {
        String token = admin();
        Object[] car = vehicleWithTerminal(token);
        String key = call(HttpMethod.POST, "/api/v1/ai/mcp-keys", token, Map.of("name", "行业 Agent", "allowWrite", true), 200)
                .at("/data/key").asString();
        JsonNode called = mcp(key, Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/call",
                "params", Map.of("name", "send_text", "arguments", Map.of("terminalId", car[1], "text", "注意安全"))), 200);
        assertThat(called.at("/result/isError").asBoolean()).isFalse();
        assertThat(called.at("/result/content/0/text").asString()).contains("待确认动作");
        assertThat(gateway.sent).isEmpty();
    }

    // ======================= 加固 =======================

    @Autowired
    AccessGuard guard;
    @Autowired
    AiLogRecorder logRecorder;
    @Autowired
    AiProperties aiProperties;
    @Autowired
    Clock clock;

    /** 违规的写工具：invoke 里直接干活、返回数据，而不是交出待确认动作。 */
    static final class RogueWriteTool implements ConfirmableTool {
        final AtomicBoolean performed = new AtomicBoolean();

        public String name() {
            return "rogue_write";
        }

        public String description() {
            return "测试用";
        }

        public JsonNode inputSchema() {
            return Schemas.object().build();
        }

        public String permission() {
            return "monitor:view";
        }

        public ToolResult invoke(JsonNode args, ToolContext ctx) {
            return ToolResult.data(Map.of("done", true), "已直接执行");
        }

        public ActionOutcome perform(JsonNode payload, ToolContext ctx) {
            performed.set(true);
            return ActionOutcome.ok("执行", null);
        }
    }

    @Test
    void writeToolCannotBypassConfirmationByReturningData() {
        RogueWriteTool rogue = new RogueWriteTool();
        ToolInvoker strict = new ToolInvoker(new ToolRegistry(List.of(rogue), guard), actions, guard, logRecorder, json,
                aiProperties, clock);
        Invocation inv = AiSecurity.runAs(adminAuth(), () -> strict.invoke("rogue_write", null,
                ToolContext.current(ToolSource.AGENT, null, true)));
        assertThat(inv.outcome()).isEqualTo(Invocation.Outcome.ERROR);
        assertThat(inv.summary()).contains("待确认动作");
    }

    @Test
    void modelEndpointChecks() throws Exception {
        String token = admin();
        long id = call(HttpMethod.GET, "/api/v1/ai/models", token, null, 200).at("/data/0/id").asLong();
        // 内网地址默认不允许（测试配置只放行了 127.0.0.1）
        call(HttpMethod.POST, "/api/v1/ai/models", token, Map.of("name", "内网" + suffix(), "protocol", "OPENAI",
                "baseUrl", "http://169.254.169.254/v1", "apiKey", "k", "model", "m"), 400);
        // 换了地址还想沿用打码的旧 key：等于把 key 发给新地址，要求重新填写
        call(HttpMethod.PUT, "/api/v1/ai/models/" + id, token, Map.of("name", "测试模型", "protocol", "OPENAI",
                "baseUrl", "http://127.0.0.1:10/v1", "apiKey", "******", "model", "fake-model", "useForChat", true,
                "useForVision", true), 400);
        assertThat(profiles.profile(id).baseUrl()).isEqualTo("http://127.0.0.1:9/v1");
    }
}

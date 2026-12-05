package io.github.xiaowuiot.vehicle.ai;

import io.github.xiaowuiot.vehicle.AiTestApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 默认关闭：所有 AI 接口返回「未启用」，状态接口照常可用，平台其他接口不受影响。
 */
@SpringBootTest(classes = AiTestApplication.class, properties = {
        "vh.ai.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:vh-ai-off;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1"
})
@AutoConfigureMockMvc
class AiDisabledTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JsonMapper json;

    private String token() throws Exception {
        MvcResult r = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", "admin", "password", "Admin12345")))).andReturn();
        return json.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8)).at("/data/tokens/accessToken").asString();
    }

    private JsonNode get200or503(String url, String token, int expected) throws Exception {
        MvcResult r = mvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, "Bearer " + token)).andReturn();
        String body = r.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(r.getResponse().getStatus()).as(url + " -> " + body).isEqualTo(expected);
        return json.readTree(body);
    }

    @Test
    void everyAiEndpointSaysDisabled() throws Exception {
        String token = token();
        for (String url : new String[]{"/api/v1/ai/conversations", "/api/v1/ai/models", "/api/v1/ai/actions",
                "/api/v1/ai/alarm-reviews", "/api/v1/ai/patrols", "/api/v1/ai/mcp-keys", "/api/v1/ai/packets/protocols"}) {
            JsonNode body = get200or503(url, token, 503);
            assertThat(body.get("code").asInt()).isEqualTo(AiError.DISABLED.code());
            assertThat(body.get("message").asString()).contains("未启用");
        }
        MvcResult chat = mvc.perform(post("/api/v1/ai/chat").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"message\":\"你好\"}")).andReturn();
        assertThat(chat.getResponse().getStatus()).isEqualTo(503);

        JsonNode status = get200or503("/api/v1/ai/status", token, 200);
        assertThat(status.at("/data/enabled").asBoolean()).isFalse();
        assertThat(status.at("/data/chatReady").asBoolean()).isFalse();

        // 平台其他接口不受影响
        get200or503("/api/v1/monitor/summary", token, 200);
        get200or503("/api/v1/screen/stats", token, 200);

        // 大屏播报 AI 没启用时用模板，照样能用
        MvcResult briefing = mvc.perform(post("/api/v1/screen/briefing")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)).andReturn();
        assertThat(briefing.getResponse().getStatus()).isEqualTo(200);
        JsonNode b = json.readTree(briefing.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(b.at("/data/ai").asBoolean()).isFalse();
        assertThat(b.at("/data/text").asString()).contains("平台共有车辆");
    }

    @Test
    void mcpIsUnavailable() throws Exception {
        MvcResult r = mvc.perform(post("/mcp").contentType(MediaType.APPLICATION_JSON)
                .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\"}")).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(503);
    }
}

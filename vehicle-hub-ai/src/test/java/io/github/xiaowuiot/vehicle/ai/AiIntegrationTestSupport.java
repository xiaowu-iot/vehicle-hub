package io.github.xiaowuiot.vehicle.ai;

import io.github.xiaowuiot.vehicle.AiTestApplication;
import io.github.xiaowuiot.vehicle.ai.agent.AiSecurity;
import io.github.xiaowuiot.vehicle.platform.security.AuthorityCache;
import io.github.xiaowuiot.vehicle.platform.security.PlatformAuthentication;
import io.github.xiaowuiot.vehicle.platform.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * AI 模块接口级测试的公共部分：完整装配平台 + 互联 + AI（H2 内存库），模型用假的客户端。
 */
@SpringBootTest(classes = AiTestApplication.class)
@AutoConfigureMockMvc
public abstract class AiIntegrationTestSupport {

    protected static final String ADMIN_PASSWORD = "Admin12345";

    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected JsonMapper json;
    @Autowired
    protected AiTestApplication.FakeChatClient model;
    @Autowired
    protected AiTestApplication.CountingGateway gateway;
    @Autowired
    protected AuthorityCache authorities;
    @Autowired
    protected UserRepository users;

    private static volatile boolean modelConfigured;

    @BeforeEach
    void resetFakes() throws Exception {
        model.reset();
        gateway.sent.clear();
        if (!modelConfigured) {
            call(HttpMethod.POST, "/api/v1/ai/models", admin(), Map.of("name", "测试模型", "protocol", "OPENAI",
                    "baseUrl", "http://127.0.0.1:9/v1", "apiKey", "sk-secret-123", "model", "fake-model",
                    "useForChat", true, "useForVision", true), 200);
            modelConfigured = true;
        }
    }

    protected static String suffix() {
        return Integer.toString(ThreadLocalRandom.current().nextInt(100_000, 999_999));
    }

    protected String admin() throws Exception {
        JsonNode r = call(HttpMethod.POST, "/api/v1/auth/login", null, Map.of("username", "admin", "password", ADMIN_PASSWORD), 200);
        return r.at("/data/tokens/accessToken").asString();
    }

    protected long adminId() {
        return users.findByUsername("admin").orElseThrow().getId();
    }

    protected PlatformAuthentication adminAuth() {
        return AiSecurity.authenticate(authorities, adminId()).orElseThrow();
    }

    protected JsonNode call(HttpMethod method, String url, String token, Object body, int expectedStatus) throws Exception {
        MockHttpServletRequestBuilder req = request(method, url).accept(MediaType.APPLICATION_JSON);
        if (token != null) {
            req.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        if (body != null) {
            req.contentType(MediaType.APPLICATION_JSON).content(body instanceof String s ? s : json.writeValueAsString(body));
        }
        MvcResult result = mvc.perform(req).andReturn();
        String text = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(result.getResponse().getStatus()).as("%s %s -> %s", method, url, text).isEqualTo(expectedStatus);
        return text.isEmpty() ? json.createObjectNode() : json.readTree(text);
    }

    /** 建一辆车并绑一个 138 开头的终端（假网关视为在线），返回 [车辆 ID, 终端号]。 */
    protected Object[] vehicleWithTerminal(String token) throws Exception {
        String s = suffix();
        String plate = "粤B" + s.substring(1);
        String terminalId = "138" + s + "01";
        long vehicleId = Long.parseLong(call(HttpMethod.POST, "/api/v1/vehicles", token,
                Map.of("plateNo", plate, "plateColor", 2, "orgId", 1, "vehicleType", "重型货车"), 200).get("data").asString());
        long terminalPk = Long.parseLong(call(HttpMethod.POST, "/api/v1/terminals", token,
                Map.of("terminalId", terminalId, "orgId", 1), 200).get("data").asString());
        call(HttpMethod.POST, "/api/v1/terminals/" + terminalPk + "/bind", token, Map.of("vehicleId", vehicleId), 200);
        return new Object[]{vehicleId, terminalId, plate};
    }
}

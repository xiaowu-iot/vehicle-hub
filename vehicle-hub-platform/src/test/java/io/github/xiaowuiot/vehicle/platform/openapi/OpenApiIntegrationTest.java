package io.github.xiaowuiot.vehicle.platform.openapi;

import io.github.xiaowuiot.vehicle.platform.IntegrationTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * 开放接口：令牌校验（缺失、无效、过期、IP 白名单、限流）、组织范围、指令权限、报警增量拉取。
 */
class OpenApiIntegrationTest extends IntegrationTestSupport {

    String admin;
    String s;
    long orgA;
    long vehicleA;
    long vehicleB;
    String terminalA;

    @BeforeEach
    void setUp() throws Exception {
        admin = admin();
        s = suffix();
        orgA = createdId(call(HttpMethod.POST, "/api/v1/orgs", admin, Map.of("name", "甲" + s, "parentId", 1), 200));
        long orgB = createdId(call(HttpMethod.POST, "/api/v1/orgs", admin, Map.of("name", "乙" + s, "parentId", 1), 200));
        vehicleA = createdId(call(HttpMethod.POST, "/api/v1/vehicles", admin,
                Map.of("plateNo", "鲁A" + s.substring(1), "plateColor", 2, "orgId", orgA), 200));
        vehicleB = createdId(call(HttpMethod.POST, "/api/v1/vehicles", admin,
                Map.of("plateNo", "鲁B" + s.substring(1), "plateColor", 2, "orgId", orgB), 200));
        terminalA = "138" + s + "66";
        long t = createdId(call(HttpMethod.POST, "/api/v1/terminals", admin, Map.of("terminalId", terminalA,
                "orgId", orgA), 200));
        call(HttpMethod.POST, "/api/v1/terminals/" + t + "/bind", admin, Map.of("vehicleId", vehicleA), 200);
    }

    private String createToken(Map<String, Object> extra) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("name", "第三方" + s, "orgId", orgA, "scope", "READ_ONLY"));
        body.putAll(extra);
        JsonNode created = call(HttpMethod.POST, "/api/v1/open-tokens", admin, body, 200);
        String token = created.at("/data/token").asString();
        assertThat(token).startsWith("vho_");
        assertThat(created.at("/data/info/tokenPrefix").asString()).doesNotContain(token.substring(12));
        return token;
    }

    private JsonNode open(HttpMethod method, String url, String token, String ip, Object body, int status)
            throws Exception {
        MockHttpServletRequestBuilder req = request(method, url).accept(MediaType.APPLICATION_JSON);
        if (token != null) {
            req.header("Authorization", "Bearer " + token);
        }
        if (ip != null) {
            req.with(r -> {
                r.setRemoteAddr(ip);
                return r;
            });
        }
        if (body != null) {
            req.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        }
        MvcResult result = mvc.perform(req).andReturn();
        String text = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(result.getResponse().getStatus()).as("%s %s -> %s", method, url, text).isEqualTo(status);
        return json.readTree(text);
    }

    @Test
    void tokenScopeLimitsVisibleVehicles() throws Exception {
        String token = createToken(Map.of());
        JsonNode list = open(HttpMethod.GET, "/open/v1/vehicles?keyword=" + s.substring(1), token, null, null, 200);
        assertThat(list.at("/data/total").asInt()).isEqualTo(1);
        assertThat(list.at("/data/items/0/id").asLong()).isEqualTo(vehicleA);

        open(HttpMethod.GET, "/open/v1/vehicles/" + vehicleA + "/status", token, null, null, 200);
        open(HttpMethod.GET, "/open/v1/vehicles/" + vehicleB + "/status", token, null, null, 403);

        JsonNode positions = open(HttpMethod.GET, "/open/v1/positions?vehicleIds=" + vehicleA + "," + vehicleB, token,
                null, null, 200);
        assertThat(positions.at("/data/items").size()).isEqualTo(1);
        assertThat(positions.at("/data/items/0/vehicleId").asLong()).isEqualTo(vehicleA);

        JsonNode feed = open(HttpMethod.GET, "/open/v1/alarms?cursor=0&limit=10", token, null, null, 200);
        assertThat(feed.at("/data/nextCursor").isNumber() || feed.at("/data/nextCursor").isString()).isTrue();

        // 只读令牌不能下发指令
        JsonNode denied = open(HttpMethod.POST, "/open/v1/commands", token, null,
                Map.of("vehicleId", vehicleA, "command", Map.of("type", "QUERY_LOCATION")), 403);
        assertThat(denied.at("/code").asInt()).isEqualTo(20706);
    }

    @Test
    void commandScopeCanSend() throws Exception {
        String token = createToken(Map.of("scope", "COMMAND"));
        JsonNode sent = open(HttpMethod.POST, "/open/v1/commands", token, null,
                Map.of("vehicleId", vehicleA, "command", Map.of("type", "QUERY_LOCATION")), 200);
        assertThat(sent.at("/data/status").asString()).isEqualTo("SUCCESS");
        assertThat(sent.at("/data/operatorName").asString()).isEqualTo("openapi:第三方" + s);
        // 令牌组织之外的车辆不行
        open(HttpMethod.POST, "/open/v1/commands", token, null,
                Map.of("vehicleId", vehicleB, "command", Map.of("type", "QUERY_LOCATION")), 403);
    }

    @Test
    void missingInvalidExpiredTokens() throws Exception {
        assertThat(open(HttpMethod.GET, "/open/v1/vehicles", null, null, null, 401).at("/code").asInt())
                .isEqualTo(20701);
        assertThat(open(HttpMethod.GET, "/open/v1/vehicles", "vho_notatoken", null, null, 401).at("/code").asInt())
                .isEqualTo(20702);
        String expired = createToken(Map.of("expiresAt", Instant.now().minusSeconds(60).toString()));
        assertThat(open(HttpMethod.GET, "/open/v1/vehicles", expired, null, null, 401).at("/code").asInt())
                .isEqualTo(20703);
        // 后台登录令牌（JWT）不能当开放令牌用
        open(HttpMethod.GET, "/open/v1/vehicles", admin, null, null, 401);
    }

    @Test
    void disabledTokenRejectedImmediately() throws Exception {
        String token = createToken(Map.of());
        open(HttpMethod.GET, "/open/v1/vehicles", token, null, null, 200);
        JsonNode page = call(HttpMethod.GET, "/api/v1/open-tokens?keyword=第三方" + s, admin, null, 200);
        long id = page.at("/data/items/0/id").asLong();
        call(HttpMethod.PUT, "/api/v1/open-tokens/" + id, admin, Map.of("name", "第三方" + s, "orgId", orgA,
                "scope", "READ_ONLY", "enabled", false), 200);
        open(HttpMethod.GET, "/open/v1/vehicles", token, null, null, 401);
    }

    @Test
    void ipWhitelistAndRateLimit() throws Exception {
        String token = createToken(Map.of("ipWhitelist", "10.0.0.0/8", "rateLimit", 2));
        assertThat(open(HttpMethod.GET, "/open/v1/vehicles", token, "127.0.0.1", null, 403).at("/code").asInt())
                .isEqualTo(20704);
        open(HttpMethod.GET, "/open/v1/vehicles", token, "10.1.2.3", null, 200);
        open(HttpMethod.GET, "/open/v1/vehicles", token, "10.1.2.3", null, 200);
        assertThat(open(HttpMethod.GET, "/open/v1/vehicles", token, "10.1.2.3", null, 429).at("/code").asInt())
                .isEqualTo(20705);
    }

    @Test
    void openApiDocsHaveOpenGroup() throws Exception {
        MvcResult r = mvc.perform(request(HttpMethod.GET, "/v3/api-docs/open")).andReturn();
        String doc = r.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(doc).contains("/open/v1/vehicles").contains("open-token").doesNotContain("/api/v1/alarms");
        assertThat(List.of(doc.contains("/open/v1/alarms"))).containsExactly(true);
    }
}

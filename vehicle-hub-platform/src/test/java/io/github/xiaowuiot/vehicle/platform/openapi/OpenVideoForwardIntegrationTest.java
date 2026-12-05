package io.github.xiaowuiot.vehicle.platform.openapi;

import io.github.xiaowuiot.vehicle.platform.IntegrationTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * 开放接口取视频转发地址：令牌认证、按令牌组织限定车辆和终端、参数校验。
 */
class OpenVideoForwardIntegrationTest extends IntegrationTestSupport {

    String admin;
    String s;
    long orgA;
    long vehicleA;
    long vehicleB;
    String terminalA;
    String terminalB;
    String token;
    String readOnlyToken;

    @BeforeEach
    void setUp() throws Exception {
        admin = admin();
        s = suffix();
        orgA = createdId(call(HttpMethod.POST, "/api/v1/orgs", admin, Map.of("name", "视频甲" + s, "parentId", 1), 200));
        long orgB = createdId(call(HttpMethod.POST, "/api/v1/orgs", admin, Map.of("name", "视频乙" + s, "parentId", 1), 200));
        vehicleA = createdId(call(HttpMethod.POST, "/api/v1/vehicles", admin,
                Map.of("plateNo", "苏A" + s.substring(1), "plateColor", 2, "orgId", orgA), 200));
        vehicleB = createdId(call(HttpMethod.POST, "/api/v1/vehicles", admin,
                Map.of("plateNo", "苏B" + s.substring(1), "plateColor", 2, "orgId", orgB), 200));
        terminalA = "139" + s + "11";
        terminalB = "139" + s + "22";
        long ta = createdId(call(HttpMethod.POST, "/api/v1/terminals", admin, Map.of("terminalId", terminalA,
                "orgId", orgA), 200));
        call(HttpMethod.POST, "/api/v1/terminals/" + ta + "/bind", admin, Map.of("vehicleId", vehicleA), 200);
        createdId(call(HttpMethod.POST, "/api/v1/terminals", admin, Map.of("terminalId", terminalB, "orgId", orgB), 200));
        token = call(HttpMethod.POST, "/api/v1/open-tokens", admin,
                Map.of("name", "视频对接" + s, "orgId", orgA, "scope", "COMMAND"), 200).at("/data/token").asString();
        readOnlyToken = call(HttpMethod.POST, "/api/v1/open-tokens", admin,
                Map.of("name", "只读对接" + s, "orgId", orgA, "scope", "READ_ONLY"), 200).at("/data/token").asString();
    }

    private JsonNode open(String query, String bearer, int status) throws Exception {
        var req = get("/open/v1/video/urls?" + query).accept(MediaType.APPLICATION_JSON);
        if (bearer != null) {
            req.header("Authorization", "Bearer " + bearer);
        }
        MvcResult result = mvc.perform(req).andReturn();
        String text = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(result.getResponse().getStatus()).as("%s -> %s", query, text).isEqualTo(status);
        return json.readTree(text);
    }

    @Test
    void returnsUrlsForVehiclesAndTerminalsInTheTokensOrg() throws Exception {
        JsonNode byVehicle = open("vehicleId=" + vehicleA + "&channel=2", token, 200);
        assertThat(byVehicle.at("/data/terminalId").asString()).isEqualTo(terminalA);
        assertThat(byVehicle.at("/data/channel").asInt()).isEqualTo(2);
        assertThat(byVehicle.at("/data/stream").asString()).isEqualTo("live/" + terminalA + "_2");
        assertThat(byVehicle.at("/data/urls/flv").asString()).endsWith(".live.flv?token=t");
        assertThat(byVehicle.at("/data/expiresAt").isMissingNode()).isFalse();

        JsonNode byTerminal = open("terminalId=" + terminalA + "&channel=1", token, 200);
        assertThat(byTerminal.at("/data/stream").asString()).isEqualTo("live/" + terminalA + "_1");
    }

    @Test
    void readOnlyTokensCannotObtainUrls() throws Exception {
        // 取地址会让终端推流、耗流量，和下发指令一样需要 COMMAND 权限
        assertThat(open("vehicleId=" + vehicleA + "&channel=1", readOnlyToken, 403).at("/code").asInt()).isEqualTo(20706);
    }

    @Test
    void otherOrgsVehiclesAndTerminalsAreForbidden() throws Exception {
        open("vehicleId=" + vehicleB + "&channel=1", token, 403);
        open("terminalId=" + terminalB + "&channel=1", token, 403);
    }

    @Test
    void validatesParametersAndRequiresAToken() throws Exception {
        open("channel=1", token, 400);
        open("vehicleId=" + vehicleA + "&channel=0", token, 400);
        open("vehicleId=" + vehicleA, token, 400);
        assertThat(open("vehicleId=" + vehicleA + "&channel=1", null, 401).at("/code").asInt()).isEqualTo(20701);
        // 后台登录令牌不能当开放令牌用
        open("vehicleId=" + vehicleA + "&channel=1", admin, 401);
    }
}

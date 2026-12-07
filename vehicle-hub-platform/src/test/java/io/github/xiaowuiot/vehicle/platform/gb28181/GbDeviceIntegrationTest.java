package io.github.xiaowuiot.vehicle.platform.gb28181;

import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.gb28181.GbChannelInfo;
import io.github.xiaowuiot.vehicle.core.gb28181.GbCredentials;
import io.github.xiaowuiot.vehicle.core.gb28181.GbReport;
import io.github.xiaowuiot.vehicle.platform.IntegrationTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 国标设备台账：登记、凭据、注册自动建档、目录同步、通道绑车、终端目录解析、开放接口取国标通道地址、设置校验。
 */
class GbDeviceIntegrationTest extends IntegrationTestSupport {

    @Autowired
    GbDeviceService service;
    @Autowired
    GbReportSink sink;
    @Autowired
    DeviceDirectory directory;

    String admin;
    String s;
    long orgId;
    long vehicleId;
    String deviceId;

    @BeforeEach
    void setUp() throws Exception {
        admin = admin();
        s = suffix();
        orgId = createdId(call(HttpMethod.POST, "/api/v1/orgs", admin, Map.of("name", "国标" + s, "parentId", 1), 200));
        vehicleId = createdId(call(HttpMethod.POST, "/api/v1/vehicles", admin,
                Map.of("plateNo", "浙A" + s.substring(1), "plateColor", 2, "orgId", orgId), 200));
        deviceId = "3402000000132" + s + "1";
    }

    private static GbChannelInfo channel(String id, String name, boolean online, String typeCode) {
        return new GbChannelInfo(id, name, "Hik", "PTZ", null, null, null, online, 1, 120.1, 30.2, typeCode, false,
                Map.of("Name", name, "Info.PTZType", "1"));
    }

    @Test
    void ledgerCatalogBindingAndOpenApi() throws Exception {
        long id = createdId(call(HttpMethod.POST, "/api/v1/gb28181/devices", admin,
                Map.of("deviceId", deviceId, "name", "车载云台", "password", "pass" + s, "orgId", orgId), 200));
        call(HttpMethod.POST, "/api/v1/gb28181/devices", admin, Map.of("deviceId", deviceId, "orgId", orgId), 409);
        call(HttpMethod.POST, "/api/v1/gb28181/devices", admin, Map.of("deviceId", "123", "orgId", orgId), 400);

        assertThat(service.lookup(deviceId)).isEqualTo(new GbCredentials.Lookup(GbCredentials.Status.ALLOWED,
                "pass" + s));
        JsonNode view = call(HttpMethod.GET, "/api/v1/gb28181/devices/" + id, admin, null, 200).get("data");
        assertThat(view.get("passwordSet").asBoolean()).isTrue();
        assertThat(view.has("password")).isFalse();
        assertThat(view.get("online").asBoolean()).isFalse();

        // 注册上来、目录同步：业务分组（215）不是摄像机，不进通道表
        sink.registered(deviceId, new GbReport.Registered(true, "10.0.0.8:5060", "UDP", "2016", "IPC", "MD5", 3600),
                Instant.now());
        String ch1 = deviceId.substring(0, 10) + "131" + s + "1";
        String ch2 = deviceId.substring(0, 10) + "131" + s + "2";
        sink.catalog(deviceId, new GbReport.CatalogReceived(3, List.of(channel(ch1, "前方", true, "131"),
                channel(ch2, "后方", false, "131"), channel(deviceId.substring(0, 10) + "215" + s + "9", "分组", true,
                        "215"))));
        JsonNode channels = call(HttpMethod.GET, "/api/v1/gb28181/devices/" + id + "/channels", admin, null, 200)
                .get("data");
        assertThat(channels).hasSize(2);
        assertThat(channels.get(0).get("channelId").asString()).isEqualTo(ch1);
        assertThat(channels.get(0).get("ptz").asBoolean()).isTrue();
        assertThat(channels.get(0).at("/fields/Info.PTZType").asString()).isEqualTo("1");
        JsonNode device = call(HttpMethod.GET, "/api/v1/gb28181/devices/" + id, admin, null, 200).get("data");
        assertThat(device.get("channelCount").asInt()).isEqualTo(2);
        assertThat(device.get("transport").asString()).isEqualTo("UDP");
        assertThat(device.get("gbVersion").asString()).isEqualTo("2016");

        // 通道绑车：车辆视频页能看到，设备编码在终端目录里解析到这辆车
        long ch1Row = channels.get(0).get("id").asLong();
        call(HttpMethod.POST, "/api/v1/gb28181/channels/" + ch1Row + "/bind", admin, Map.of("vehicleId", vehicleId), 200);
        JsonNode ofVehicle = call(HttpMethod.GET, "/api/v1/gb28181/channels?vehicleId=" + vehicleId, admin, null, 200)
                .get("data");
        assertThat(ofVehicle).hasSize(1);
        assertThat(ofVehicle.get(0).get("plateNo").asString()).isEqualTo("浙A" + s.substring(1));
        assertThat(directory.resolve(deviceId).vehicleId()).isEqualTo(vehicleId);
        assertThat(directory.resolve(deviceId).orgId()).isEqualTo(orgId);

        // 重新同步目录：前方没了但绑了车，保留并标成不在线；后方没绑车，删掉
        sink.catalog(deviceId, new GbReport.CatalogReceived(0, List.of()));
        JsonNode after = call(HttpMethod.GET, "/api/v1/gb28181/devices/" + id + "/channels", admin, null, 200)
                .get("data");
        assertThat(after).hasSize(1);
        assertThat(after.get(0).get("channelId").asString()).isEqualTo(ch1);
        assertThat(after.get(0).get("online").asBoolean()).isFalse();

        // 开放接口按国标通道取地址
        String token = call(HttpMethod.POST, "/api/v1/open-tokens", admin,
                Map.of("name", "国标对接" + s, "orgId", orgId, "scope", "COMMAND"), 200).at("/data/token").asString();
        var result = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/open/v1/video/urls?gbChannelId=" + ch1).header("Authorization", "Bearer " + token)).andReturn();
        JsonNode open = json.readTree(result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(open.at("/data/stream").asString()).isEqualTo("rtp/" + deviceId + "_" + ch1);
        assertThat(open.at("/data/channelId").asString()).isEqualTo(ch1);

        // 停用：凭据变成停用
        call(HttpMethod.PUT, "/api/v1/gb28181/devices/" + id, admin,
                Map.of("deviceId", deviceId, "status", "DISABLED", "orgId", orgId), 200);
        assertThat(service.lookup(deviceId).status()).isEqualTo(GbCredentials.Status.DISABLED);

        // 解绑后终端目录不再指向车辆
        call(HttpMethod.POST, "/api/v1/gb28181/channels/" + ch1Row + "/unbind", admin, null, 200);
        assertThat(directory.resolve(deviceId).vehicleId()).isNull();

        call(HttpMethod.DELETE, "/api/v1/gb28181/devices/" + id, admin, null, 200);
        assertThat(service.lookup(deviceId).status()).isEqualTo(GbCredentials.Status.UNKNOWN);
    }

    @Test
    void unknownDeviceIsAutoRegisteredOnFirstRegistration() throws Exception {
        assertThat(service.lookup(deviceId).status()).isEqualTo(GbCredentials.Status.UNKNOWN);
        sink.registered(deviceId, new GbReport.Registered(true, "10.0.0.9:5060", "TCP", "2022", "NVR", "SHA-256", 3600),
                Instant.now());
        JsonNode page = call(HttpMethod.GET, "/api/v1/gb28181/devices?keyword=" + deviceId, admin, null, 200)
                .get("data");
        assertThat(page.get("total").asInt()).isEqualTo(1);
        assertThat(page.at("/items/0/gbVersion").asString()).isEqualTo("2022");
        // 自动建档的设备没有单独密码，用默认密码
        assertThat(service.lookup(deviceId)).isEqualTo(new GbCredentials.Lookup(GbCredentials.Status.ALLOWED, null));
    }

    @Test
    void settingsAreValidated() throws Exception {
        call(HttpMethod.PUT, "/api/v1/settings", admin, Map.of("gb28181.server-id", "123"), 400);
        call(HttpMethod.PUT, "/api/v1/settings", admin, Map.of("gb28181.stream-transport", "TCP_ACTIVE"), 400);
        call(HttpMethod.PUT, "/api/v1/settings", admin, Map.of("gb28181.port", "70000"), 400);
        call(HttpMethod.PUT, "/api/v1/settings", admin, Map.of("gb28181.media-ip", "203.0.113.10",
                "gb28181.stream-transport", "TCP_PASSIVE", "gb28181.auth-algorithm", "SHA-256"), 200);
        call(HttpMethod.PUT, "/api/v1/settings", admin, Map.of("gb28181.media-ip", "", "gb28181.stream-transport", "",
                "gb28181.auth-algorithm", ""), 200);
        // 本测试上下文没有接入角色：SIP 服务状态为空
        JsonNode server = call(HttpMethod.GET, "/api/v1/gb28181/server", admin, null, 200).get("data");
        assertThat(server == null || server.isNull()).isTrue();
    }
}

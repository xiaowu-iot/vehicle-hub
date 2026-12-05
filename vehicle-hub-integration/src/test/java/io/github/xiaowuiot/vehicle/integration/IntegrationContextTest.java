package io.github.xiaowuiot.vehicle.integration;

import com.sun.net.httpserver.HttpServer;
import io.github.xiaowuiot.vehicle.IntegrationTestApplication;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809AdminService;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809Event;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809EventKind;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809EventStore;
import io.github.xiaowuiot.vehicle.integration.jt809.lower.Jt809LowerService;
import io.github.xiaowuiot.vehicle.integration.jt809.mock.MockUpperPlatform;
import io.github.xiaowuiot.vehicle.integration.push.FilterCondition;
import io.github.xiaowuiot.vehicle.integration.push.PushDtos;
import io.github.xiaowuiot.vehicle.integration.push.PushSubscriptionService;
import io.github.xiaowuiot.vehicle.integration.push.PushTargetConfig;
import io.github.xiaowuiot.vehicle.integration.push.PushTargetService;
import io.github.xiaowuiot.vehicle.integration.support.SecretCipher;
import io.github.xiaowuiot.vehicle.integration.support.VehicleScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * 整个模块装配起来跑一遍：Flyway、JPA、热更新、事件总线订阅。推送从后台配置到真的收到；
 * 809 下级链路对接内置的模拟上级，查岗从收到到回答。
 */
@SpringBootTest(classes = IntegrationTestApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE)
class IntegrationContextTest {

    private static final int MOCK_PORT = TestSupport.freePort();
    private static final List<String> HOOK_BODIES = new CopyOnWriteArrayList<>();
    private static HttpServer hook;
    private static Path dataDir;

    @Autowired
    EventBus bus;
    @Autowired
    PushTargetService targets;
    @Autowired
    PushSubscriptionService subscriptions;
    @Autowired
    Jt809AdminService jt809Admin;
    @Autowired
    Jt809LowerService jt809Lower;
    @Autowired
    Jt809EventStore jt809Events;
    @Autowired
    MockUpperPlatform mockUpper;
    @Autowired
    JsonMapper json;

    @BeforeAll
    static void startHook() throws IOException {
        hook = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        hook.createContext("/hook", ex -> {
            HOOK_BODIES.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            ex.sendResponseHeaders(204, -1);
            ex.close();
        });
        hook.start();
    }

    @AfterAll
    static void stopHook() {
        hook.stop(0);
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        dataDir = Files.createTempDirectory("vh-integration-it");
        registry.add("vh.data-dir", dataDir::toString);
        registry.add("spring.datasource.url", () -> "jdbc:h2:mem:it;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
        registry.add("spring.jpa.properties.hibernate.jdbc.time_zone", () -> "UTC");
        registry.add("vh.integration.jt809.mock-upper.enabled", () -> "true");
        // 推送接收端在本机
        registry.add("vh.integration.outbound.allow-loopback", () -> "true");
        registry.add("vh.integration.jt809.mock-upper.port", () -> MOCK_PORT);
    }

    private static DeviceRef car() {
        return new DeviceRef("13800138000", 1L, 100L, "粤B12345", 2, null, 7L);
    }

    private static HubEvent.LocationReported location(double speed) {
        Position p = Position.builder().lng(114.05).lat(22.54).speed(speed).direction(90).gpsTime(Instant.now())
                .statusFlags(3).build();
        return new HubEvent.LocationReported(car(), p, false, Instant.now());
    }

    @Test
    void pushConfiguredInBackOfficeTakesEffectWithoutRestart() {
        String url = "http://127.0.0.1:" + hook.getAddress().getPort() + "/hook";
        var target = targets.create(new PushDtos.TargetForm("本地接收端", new PushTargetConfig.Webhook(url, Map.of(),
                "it-secret", 2000, false, null), true, 0, 5, null));
        // 秘密字段只写不读
        assertThat(((PushTargetConfig.Webhook) target.config()).secret()).isEqualTo(SecretCipher.MASK);
        subscriptions.create(new PushDtos.SubscriptionForm("超速位置", target.id(), Set.of("location"),
                VehicleScope.all(false), List.of(new FilterCondition("data.speed", FilterCondition.Operator.GT, 10)),
                null, true, null));

        bus.publish(location(5));
        bus.publish(location(55.5));
        await().atMost(Duration.ofSeconds(10)).until(() -> !HOOK_BODIES.isEmpty());
        await().during(Duration.ofMillis(500)).atMost(Duration.ofSeconds(2)).until(() -> HOOK_BODIES.size() == 1);
        JsonNode msg = json.readTree(HOOK_BODIES.getFirst());
        assertThat(msg.get("type").asString()).isEqualTo("location");
        assertThat(msg.get("device").get("plateNo").asString()).isEqualTo("粤B12345");
        assertThat(msg.get("data").get("speed").asDouble()).isEqualTo(55.5);

        // 测试连通：真的发一条 type=test
        var result = targets.test(target.id());
        assertThat(result.success()).isTrue();
        await().atMost(Duration.ofSeconds(5)).until(() -> HOOK_BODIES.stream().anyMatch(b -> b.contains("\"test\"")));
        assertThat(targets.get(target.id()).runtime().success()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void jt809LowerLinkAgainstMockUpperWithPostQueryRoundTrip() {
        var link = jt809Admin.createLink(new Jt809AdminService.LinkForm("模拟省平台", "127.0.0.1", MOCK_PORT, 10001,
                "vhmock01", 10001, "2011", "1.2.15", false, null, null, null, "127.0.0.1", TestSupport.freePort(),
                "127.0.0.1", 30, "PLAT0000001", VehicleScope.all(false), true, null));
        assertThat(link.password()).isEqualTo(SecretCipher.MASK);
        await().atMost(Duration.ofSeconds(15)).until(() -> {
            var rt = jt809Lower.linkRuntime(link.id());
            return rt.link() != null && rt.link().loggedIn() && rt.link().downLinkConnected();
        });

        // 定位：先报 0x1201 注册，再报 0x1202
        bus.publish(location(40));
        await().atMost(Duration.ofSeconds(5)).until(() -> mockUpper.status().realtimePoints() == 1);
        assertThat(jt809Lower.linkRuntime(link.id()).registered()).isEqualTo(1);

        // 上级查岗 → 存成待回答事件（15 分钟倒计时）→ 值班人员回答 → 上级收到 0x1301
        long infoId = mockUpper.postQuery("请报告今日值班人员");
        await().atMost(Duration.ofSeconds(5)).until(() -> jt809Events.search(Jt809Event.Role.LOWER, link.id(),
                Jt809EventKind.POST_QUERY, Jt809Event.Status.PENDING, 1, 10).total() == 1);
        var pending = jt809Events.search(Jt809Event.Role.LOWER, link.id(), Jt809EventKind.POST_QUERY,
                Jt809Event.Status.PENDING, 1, 10).items().getFirst();
        assertThat(pending.refId()).isEqualTo(infoId);
        assertThat(pending.remainingSeconds()).isBetween(800L, 900L);

        jt809Lower.answerPostQuery(pending.id(), "值班员王五", "tester");
        await().atMost(Duration.ofSeconds(5)).until(() -> !mockUpper.status().answers().isEmpty());
        assertThat(mockUpper.status().answers().getFirst()).contains("值班员王五");
        assertThat(jt809Events.view(jt809Events.get(pending.id())).status()).isEqualTo(Jt809Event.Status.ANSWERED);

        // 停用链路：断开
        jt809Admin.setLinkEnabled(link.id(), false);
        await().atMost(Duration.ofSeconds(5)).until(() -> !jt809Lower.linkRuntime(link.id()).running());
    }
}

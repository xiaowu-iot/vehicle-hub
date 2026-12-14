package io.github.xiaowuiot.vehicle.platform.realtime;

import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.device.Protocol;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.event.LocalEventBus;
import io.github.xiaowuiot.vehicle.core.geo.CoordinateSystem;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.platform.PlatformProperties;
import io.github.xiaowuiot.vehicle.platform.org.OrgHierarchy;
import io.github.xiaowuiot.vehicle.platform.security.AuthorityCache;
import io.github.xiaowuiot.vehicle.platform.security.SessionValidity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.offset;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RealtimeHubTest {

    private static final long ORG_A = 10L;
    private static final long ORG_B = 20L;

    private final JsonMapper json = JsonMapper.builder().build();
    private final LocalEventBus bus = new LocalEventBus();
    private RealtimeHub hub;

    @BeforeEach
    void setUp() {
        OrgHierarchy hierarchy = mock(OrgHierarchy.class);
        when(hierarchy.subtree(ORG_A)).thenReturn(Set.of(ORG_A));
        when(hierarchy.subtree(ORG_B)).thenReturn(Set.of(ORG_B));
        SessionValidity sessions = mock(SessionValidity.class);
        when(sessions.active(anyLong())).thenReturn(true);
        hub = new RealtimeHub(bus, json, hierarchy, sessions, mock(AuthorityCache.class), new PlatformProperties());
    }

    @AfterEach
    void tearDown() {
        hub.stop();
        bus.close();
    }

    private static DeviceRef device(String tid, long vehicleId, long org) {
        return new DeviceRef(tid, vehicleId, vehicleId, "京A" + vehicleId, 2, null, org);
    }

    private static HubEvent.LocationReported location(DeviceRef d, double lng, double speed, int second) {
        Position p = Position.builder().lng(lng).lat(39.9).speed(speed).direction(90)
                .gpsTime(Instant.parse("2026-12-01T00:00:00Z").plusSeconds(second)).statusFlags(0b11).build();
        return new HubEvent.LocationReported(d, p, false, Instant.now());
    }

    private RealtimeClient connect(String id, long org, boolean superAdmin, List<String> inbox) {
        return hub.register(id, new RealtimeClient.Viewer(1, id, org, superAdmin, 1), inbox::add);
    }

    private List<JsonNode> messages(List<String> inbox, String type) {
        return inbox.stream().map(json::readTree).filter(n -> type.equals(n.get("type").asString())).toList();
    }

    @Test
    void mergesLocationsOfSameVehicleWithinWindowAndFiltersByDataScope() {
        List<String> inboxA = new CopyOnWriteArrayList<>();
        List<String> inboxAdmin = new CopyOnWriteArrayList<>();
        connect("a", ORG_A, false, inboxA);
        connect("admin", 1L, true, inboxAdmin);

        DeviceRef carA = device("13800000001", 1, ORG_A);
        DeviceRef carB = device("13800000002", 2, ORG_B);
        for (int i = 0; i < 5; i++) {
            hub.onEvent(location(carA, 116.0 + i * 0.001, 10 + i, i));
        }
        hub.onEvent(location(carB, 117.0, 50, 0));
        hub.flushLocations();

        await().atMost(Duration.ofSeconds(3)).until(() -> messages(inboxAdmin, "location").size() == 1);
        await().atMost(Duration.ofSeconds(3)).until(() -> messages(inboxA, "location").size() == 1);

        // 组织 A 的用户只看到 A 的车，5 次位置合并成 1 条，取最新的
        JsonNode items = messages(inboxA, "location").getFirst().get("items");
        assertThat(items).hasSize(1);
        assertThat(items.get(0).get("terminalId").asString()).isEqualTo("13800000001");
        assertThat(items.get(0).get("lng").asDouble()).isEqualTo(116.004);
        assertThat(items.get(0).get("speed").asDouble()).isEqualTo(14.0);
        // 超级管理员看到两辆车，仍然只有一条消息
        assertThat(messages(inboxAdmin, "location").getFirst().get("items")).hasSize(2);

        // 窗口已清空：再 flush 不会重复推送
        hub.flushLocations();
        assertThat(messages(inboxA, "location")).hasSize(1);
    }

    @Test
    void reissuedEnergyDataIsNotPushedLive() {
        List<String> inbox = new CopyOnWriteArrayList<>();
        RealtimeClient client = connect("e", 1L, true, inbox);
        // 排放数据要单独订阅
        client.filter(new RealtimeClient.Filter(Set.of(), Set.of(), Set.of(EventType.ENERGY), CoordinateSystem.WGS84));
        DeviceRef car = device("LDEMA000900000001", 3, ORG_A);
        Instant now = Instant.now();
        hub.onEvent(new HubEvent.EnergyReported(car, Protocol.HJ1239, car.terminalId(), HubEvent.EnergyReported.REISSUE,
                java.util.Map.of("flow", 1), now.minusSeconds(3600), now));
        hub.onEvent(new HubEvent.EnergyReported(car, Protocol.HJ1239, car.terminalId(), 0x02,
                java.util.Map.of("flow", 2), now, now));

        await().atMost(Duration.ofSeconds(3)).until(() -> messages(inbox, EventType.ENERGY.code()).size() == 1);
        // 只推实时的那条，补发的不推
        assertThat(messages(inbox, EventType.ENERGY.code()).getFirst().toString()).contains("\"flow\":2");
    }

    @Test
    void subscriptionFilterAndCoordinateConversion() {
        List<String> inbox = new CopyOnWriteArrayList<>();
        RealtimeClient client = connect("c", ORG_A, false, inbox);
        client.filter(new RealtimeClient.Filter(Set.of(2L), Set.of(), Set.of(EventType.LOCATION, EventType.DEVICE_OFFLINE),
                CoordinateSystem.GCJ02));

        DeviceRef car1 = device("13800000001", 1, ORG_A);
        DeviceRef car2 = device("13800000003", 2, ORG_A);
        hub.onEvent(location(car1, 116.0, 10, 0));
        hub.onEvent(location(car2, 116.3, 10, 0));
        hub.onEvent(new HubEvent.DeviceDisconnected(car2, Protocol.JT808, "心跳超时", Instant.now()));
        hub.onEvent(new HubEvent.DeviceDisconnected(car1, Protocol.JT808, "心跳超时", Instant.now()));
        hub.flushLocations();

        await().atMost(Duration.ofSeconds(3)).until(() -> messages(inbox, "location").size() == 1
                && messages(inbox, EventType.DEVICE_OFFLINE.code()).size() == 1);
        JsonNode item = messages(inbox, "location").getFirst().get("items").get(0);
        assertThat(item.get("vehicleId").asLong()).isEqualTo(2L);
        // GCJ-02 在北京附近相对 WGS84 偏移约几百米
        assertThat(item.get("lng").asDouble()).isNotEqualTo(116.3).isCloseTo(116.3, offset(0.01));
        assertThat(messages(inbox, EventType.DEVICE_OFFLINE.code()).getFirst().get("data").get("device")
                .get("terminalId").asString()).isEqualTo("13800000003");
    }

    @Test
    void slowClientDropsOldMessagesWithoutBlockingOthers() throws InterruptedException {
        CountDownLatch release = new CountDownLatch(1);
        List<String> slowInbox = new CopyOnWriteArrayList<>();
        // 慢客户端：第一条消息就卡住
        hub.register("slow", new RealtimeClient.Viewer(1, "slow", ORG_A, true, 1), text -> {
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            slowInbox.add(text);
        });
        List<String> fastInbox = new CopyOnWriteArrayList<>();
        connect("fast", ORG_A, true, fastInbox);

        DeviceRef car = device("13800000001", 1, ORG_A);
        for (int i = 0; i < 600; i++) {
            hub.onEvent(location(car, 116.0 + i * 1e-5, 10, i));
            hub.flushLocations();
        }

        // 快客户端不受影响，收齐 600 条
        await().atMost(Duration.ofSeconds(5)).until(() -> messages(fastInbox, "location").size() == 600);
        RealtimeClient slow = hub.client("slow").orElseThrow();
        assertThat(slow.dropped()).isGreaterThan(0);

        release.countDown();
        // 慢客户端恢复后收到的是最新的，最旧的被丢掉了
        await().atMost(Duration.ofSeconds(5)).until(() -> slowInbox.size() > 1 && slowInbox.getLast().contains("116.00599"));
        assertThat(messages(slowInbox, "location").size()).isLessThan(600);
    }

    @Test
    void inspectionDisconnectsWhenDataScopeChanged() {
        AuthorityCache authorities = mock(AuthorityCache.class);
        SessionValidity sessions = mock(SessionValidity.class);
        when(sessions.active(anyLong())).thenReturn(true);
        RealtimeHub h = new RealtimeHub(bus, json, mock(OrgHierarchy.class), sessions, authorities, new PlatformProperties());
        h.register("moved", new RealtimeClient.Viewer(7, "u", ORG_A, false, 1), text -> { });
        h.register("same", new RealtimeClient.Viewer(8, "v", ORG_A, false, 2), text -> { });
        // 用户 7 被调到了别的组织：握手时定下的数据范围已经不对，必须断开重连
        when(authorities.get(7L)).thenReturn(Optional.of(new AuthorityCache.UserAuthority(7, "u", "u", ORG_B, false,
                true, Set.of("monitor:view"))));
        when(authorities.get(8L)).thenReturn(Optional.of(new AuthorityCache.UserAuthority(8, "v", "v", ORG_A, false,
                true, Set.of("monitor:view"))));
        h.inspect();
        assertThat(h.client("moved")).isEmpty();
        assertThat(h.client("same")).isPresent();
        h.stop();
    }
}

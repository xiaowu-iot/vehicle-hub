package io.github.xiaowuiot.vehicle.platform.realtime;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.geo.CoordinateSystem;
import io.github.xiaowuiot.vehicle.core.geo.GeoPoint;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.platform.PlatformProperties;
import io.github.xiaowuiot.vehicle.platform.org.OrgHierarchy;
import io.github.xiaowuiot.vehicle.platform.security.AuthorityCache;
import io.github.xiaowuiot.vehicle.platform.security.SessionValidity;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/**
 * 实时推送分发中心。
 * <ul>
 *   <li>位置：同一终端在合并窗口（默认 1 秒）内只保留最新一条，窗口结束时给每个客户端发一条批量消息</li>
 *   <li>上下线、报警等：立即推送</li>
 *   <li>按数据权限和客户端的订阅条件过滤；每条数据只序列化一次（按坐标系各一份），所有客户端共用</li>
 *   <li>每 30 秒巡检：退出登录 / 被停用的用户断开，发送卡死的慢客户端断开</li>
 * </ul>
 */
@Slf4j
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
public class RealtimeHub implements SmartLifecycle {

    static final Set<EventType> TYPES = Set.copyOf(EnumSet.complementOf(EnumSet.of(EventType.RAW_FRAME)));
    private static final int OUTBOX_CAPACITY = 256;

    private final EventBus bus;
    private final JsonMapper json;
    private final OrgHierarchy hierarchy;
    private final SessionValidity sessions;
    private final AuthorityCache authorities;
    private final PlatformProperties props;
    private final Map<String, RealtimeClient> clients = new ConcurrentHashMap<>();
    private final AtomicReference<Map<String, PendingLocation>> pending = new AtomicReference<>(new ConcurrentHashMap<>());
    private volatile EventBus.Subscription subscription;
    private volatile ScheduledExecutorService ticker;

    public RealtimeHub(EventBus bus, JsonMapper json, OrgHierarchy hierarchy, SessionValidity sessions,
                       AuthorityCache authorities, PlatformProperties props) {
        this.bus = bus;
        this.json = json;
        this.hierarchy = hierarchy;
        this.sessions = sessions;
        this.authorities = authorities;
        this.props = props;
    }

    // ---------------- 客户端 ----------------

    public RealtimeClient register(String id, RealtimeClient.Viewer viewer, RealtimeClient.Sink sink) {
        RealtimeClient client = new RealtimeClient(id, viewer, sink, OUTBOX_CAPACITY);
        clients.put(id, client);
        client.offer(json.writeValueAsString(Map.of("type", "welcome",
                "data", Map.of("mergeWindowMs", props.getRealtime().getMergeWindow().toMillis()))));
        return client;
    }

    public void unregister(String id) {
        RealtimeClient c = clients.remove(id);
        if (c != null) {
            c.close("连接关闭");
        }
    }

    public boolean full() {
        return clients.size() >= props.getRealtime().getMaxSessions();
    }

    public Optional<RealtimeClient> client(String id) {
        return Optional.ofNullable(clients.get(id));
    }

    public Collection<RealtimeClient> clients() {
        return clients.values();
    }

    // ---------------- 事件 ----------------

    void onEvent(HubEvent event) {
        switch (event) {
            case HubEvent.LocationReported l when !l.replay() ->
                    pending.get().put(mergeKey(l.device()), new PendingLocation(l.device(), l.position(), l.occurredAt()));
            case HubEvent.LocationReported l -> {
                // 盲区补传的旧点不实时推送
            }
            case HubEvent.EnergyReported e when e.reissue() -> {
                // 补发的排放数据是历史数据，和补传位置一样不实时推送（入库、数据推送照常）
            }
            default -> broadcast(event);
        }
    }

    /** 按车辆合并（一辆车装了定位终端和 T-Box 时只推最新的那条）；没绑车的按终端。 */
    private static String mergeKey(DeviceRef device) {
        return device.vehicleId() != null ? "v" + device.vehicleId() : "t" + device.terminalId();
    }

    private void broadcast(HubEvent event) {
        String message = null;
        for (RealtimeClient c : clients.values()) {
            if (visible(c, event.device()) && c.filter().accepts(event.type(), event.device())) {
                if (message == null) {
                    message = envelope(event);
                }
                c.offer(message);
            }
        }
    }

    /** 合并窗口结束：把这段时间每台终端的最新位置批量推出去。 */
    public void flushLocations() {
        Map<String, PendingLocation> batch = pending.getAndSet(new ConcurrentHashMap<>());
        if (batch.isEmpty() || clients.isEmpty()) {
            return;
        }
        for (RealtimeClient c : clients.values()) {
            RealtimeClient.Filter f = c.filter();
            if (!f.events().contains(EventType.LOCATION)) {
                continue;
            }
            // 可见组织每个客户端取一次：这里是「客户端数 × 车辆数」的循环，每秒一轮
            Predicate<Long> orgs = orgFilter(c.viewer());
            StringJoiner items = new StringJoiner(",", "{\"type\":\"location\",\"items\":[", "]}");
            int n = 0;
            for (PendingLocation p : batch.values()) {
                if (orgs.test(p.device().orgId()) && f.accepts(EventType.LOCATION, p.device())) {
                    items.add(p.json(f.coord()));
                    n++;
                }
            }
            if (n > 0) {
                c.offer(items.toString());
            }
        }
    }

    private boolean visible(RealtimeClient c, DeviceRef device) {
        return orgFilter(c.viewer()).test(device.orgId());
    }

    private Predicate<Long> orgFilter(RealtimeClient.Viewer v) {
        if (v.superAdmin()) {
            return org -> true;
        }
        Set<Long> subtree = hierarchy.subtree(v.orgId());
        return org -> org != null && subtree.contains(org);
    }

    private String envelope(HubEvent event) {
        return json.writeValueAsString(new Envelope(event.type().code(), event));
    }

    record Envelope(String type, Object data) {
    }

    /**
     * 位置推送项。坐标按客户端要求的坐标系转换，每种坐标系只序列化一次。
     */
    record LocationItem(Long vehicleId, String terminalId, String plateNo, Long orgId, double lng, double lat,
                        double speed, int direction, int altitude, Instant gpsTime, Instant receivedAt, boolean accOn,
                        long alarmFlags, long statusFlags, Double mileage) {
    }

    final class PendingLocation {
        private final DeviceRef device;
        private final Position position;
        private final Instant receivedAt;
        private final Map<CoordinateSystem, String> rendered = new EnumMap<>(CoordinateSystem.class);

        PendingLocation(DeviceRef device, Position position, Instant receivedAt) {
            this.device = device;
            this.position = position;
            this.receivedAt = receivedAt;
        }

        DeviceRef device() {
            return device;
        }

        /** 只在分发线程里调用，不需要加锁。 */
        String json(CoordinateSystem cs) {
            return rendered.computeIfAbsent(cs, k -> {
                Position p = position;
                GeoPoint g = p.lng() == 0 && p.lat() == 0 ? p.point() : CoordinateSystem.WGS84.convert(p.point(), k);
                return json.writeValueAsString(new LocationItem(device.vehicleId(), device.terminalId(),
                        device.plateNo(), device.orgId(), g.lng(), g.lat(), p.speed(), p.direction(), p.altitude(),
                        p.gpsTime(), receivedAt, p.accOn(), p.alarmFlags(), p.statusFlags(), p.mileage()));
            });
        }
    }

    // ---------------- 巡检 ----------------

    void inspect() {
        long now = System.nanoTime();
        long limit = props.getRealtime().getSendTimeLimit().toMillis();
        for (RealtimeClient c : clients.values()) {
            RealtimeClient.Viewer v = c.viewer();
            // 组织调整、超管标记变了也要断开：数据范围是握手时定下的，不断开会按旧范围一直推
            boolean valid = sessions.active(v.sessionId())
                    && authorities.get(v.userId()).map(a -> a.enabled() && a.has("monitor:view")
                    && a.orgId() == v.orgId() && a.superAdmin() == v.superAdmin()).orElse(false);
            if (!valid) {
                log.info("WebSocket 客户端 {}（{}）登录已失效，断开", c.id(), v.username());
                unregister(c.id());
            } else if (!c.open()) {
                clients.remove(c.id());
            } else if (c.sendingMillis(now) > limit) {
                log.info("WebSocket 客户端 {}（{}）发送超时，断开", c.id(), v.username());
                unregister(c.id());
            }
        }
    }

    @Override
    public void start() {
        subscription = bus.subscribe(new EventBus.Spec("platform-realtime", TYPES, 20_000,
                EventBus.Overflow.DROP_OLDEST, 1, 1), this::onEvent);
        long window = props.getRealtime().getMergeWindow().toMillis();
        ticker = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("vh-realtime-tick").factory());
        ticker.scheduleAtFixedRate(this::safeFlush, window, window, TimeUnit.MILLISECONDS);
        ticker.scheduleWithFixedDelay(this::safeInspect, 30, 30, TimeUnit.SECONDS);
    }

    private void safeFlush() {
        try {
            flushLocations();
        } catch (RuntimeException e) {
            log.warn("实时位置推送异常：{}", e.toString());
        }
    }

    private void safeInspect() {
        try {
            inspect();
        } catch (RuntimeException e) {
            log.warn("WebSocket 巡检异常：{}", e.toString());
        }
    }

    @Override
    public void stop() {
        if (subscription != null) {
            subscription.close(Duration.ofSeconds(1));
            subscription = null;
        }
        if (ticker != null) {
            ticker.shutdownNow();
        }
        clients.keySet().forEach(this::unregister);
    }

    @Override
    public boolean isRunning() {
        return subscription != null;
    }

    /** 比 Web 服务器先停（Web 服务器的 phase 更大，先停的是它；这里放在它之后、数据源之前）。 */
    @Override
    public int getPhase() {
        return 10;
    }
}

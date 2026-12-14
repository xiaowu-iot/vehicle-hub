package io.github.xiaowuiot.vehicle.platform.shadow;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.device.SessionRegistry;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.platform.PlatformProperties;
import io.github.xiaowuiot.vehicle.platform.common.AsyncBatchWriter;
import io.github.xiaowuiot.vehicle.platform.device.CachedDeviceDirectory;
import io.github.xiaowuiot.vehicle.platform.sensor.SensorField;
import io.github.xiaowuiot.vehicle.platform.sensor.SensorParser;
import io.github.xiaowuiot.vehicle.platform.sensor.SensorTemplateService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

/**
 * 设备影子：订阅总线，在内存里维护每台终端的最新状态，定时批量落库，重启后从库里恢复。
 * <p>
 * 总线按终端号分区，同一终端的事件只在一个消费线程里处理，影子更新不会互相覆盖；
 * 读的一方拿到的是不可变快照。上下线记录走异步批量写。
 */
@Slf4j
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
public class ShadowService implements SmartLifecycle {

    private static final Set<EventType> TYPES = EnumSet.of(EventType.DEVICE_ONLINE, EventType.DEVICE_OFFLINE,
            EventType.LOCATION, EventType.SAFETY_ALARM, EventType.PASS_THROUGH, EventType.DRIVER, EventType.ENERGY);

    private final EventBus bus;
    private final CachedDeviceDirectory directory;
    private final SensorTemplateService sensorTemplates;
    private final ObjectProvider<SessionRegistry> sessions;
    private final PlatformProperties props;
    private final Clock clock;
    private final DeviceStateStore store;
    private final AsyncBatchWriter<OnlineLog> onlineLogs;

    private final Map<String, DeviceShadow> shadows = new ConcurrentHashMap<>();
    /** 车辆 → 绑定的终端（一辆车可能有定位终端和 T-Box 两个影子） */
    private final Map<Long, Set<String>> byVehicle = new ConcurrentHashMap<>();
    private final Set<String> dirty = ConcurrentHashMap.newKeySet();
    private volatile EventBus.Subscription subscription;
    private volatile ScheduledExecutorService flusher;
    private volatile boolean running;

    public ShadowService(EventBus bus, CachedDeviceDirectory directory, SensorTemplateService sensorTemplates,
                         ObjectProvider<SessionRegistry> sessions, PlatformProperties props, Clock clock,
                         JdbcTemplate jdbc, JsonMapper json, OnlineLogRepository onlineLogRepository,
                         TransactionTemplate tx) {
        this.bus = bus;
        this.directory = directory;
        this.sensorTemplates = sensorTemplates;
        this.sessions = sessions;
        this.props = props;
        this.clock = clock;
        this.store = new DeviceStateStore(jdbc, json);
        this.onlineLogs = new AsyncBatchWriter<>("online-log", 20_000, 500, Duration.ofSeconds(1),
                batch -> tx.executeWithoutResult(s -> onlineLogRepository.saveAll(batch)));
    }

    // ---------------- 查询 ----------------

    public Optional<DeviceShadow> get(String terminalId) {
        return Optional.ofNullable(shadows.get(terminalId));
    }

    public Collection<DeviceShadow> all() {
        return shadows.values();
    }

    /** 一辆车的全部影子，主终端（目录里按车辆找到的那台）在前。 */
    public List<DeviceShadow> ofVehicle(long vehicleId) {
        Set<String> ids = byVehicle.getOrDefault(vehicleId, Set.of());
        String primary = directory.findByVehicle(vehicleId).map(DeviceRef::terminalId).orElse(null);
        return ids.stream().map(shadows::get).filter(Objects::nonNull)
                .filter(s -> Objects.equals(s.device().vehicleId(), vehicleId))
                .sorted((a, b) -> Boolean.compare(b.terminalId().equals(primary), a.terminalId().equals(primary)))
                .toList();
    }

    /** 车辆的主影子：优先主终端，其次任意一台在线的。 */
    public Optional<DeviceShadow> primaryOf(long vehicleId) {
        List<DeviceShadow> list = ofVehicle(vehicleId);
        return list.stream().filter(DeviceShadow::online).findFirst().or(() -> list.stream().findFirst());
    }

    // ---------------- 事件处理 ----------------

    void onEvent(HubEvent event) {
        Instant now = clock.instant();
        DeviceRef ref = event.device();
        String tid = ref.terminalId();
        switch (event) {
            case HubEvent.DeviceConnected e -> {
                update(ref, s -> s.withOnline(true, e.occurredAt(), e.session().protocol(), e.session().remoteAddress()));
                logOnline(ref, true, Messages.get("platform.online.up"), e.session().protocol().name(), e.session().remoteAddress(), e.occurredAt());
            }
            case HubEvent.DeviceDisconnected e -> {
                update(ref, s -> s.withOnline(false, e.occurredAt(), e.protocol(), null));
                logOnline(ref, false, e.reason(), e.protocol() == null ? null : e.protocol().name(), null, e.occurredAt());
            }
            case HubEvent.LocationReported e -> {
                Map<String, Object> sensors = sensorsFromExtras(tid, e.position());
                update(ref, s -> {
                    DeviceShadow next = e.replay() ? s.touch(now) : s.withPosition(e.position(), now);
                    return sensors.isEmpty() ? next : next.withSensors(sensors, now);
                });
            }
            case HubEvent.SafetyAlarmReported e -> update(ref, s -> s.withSafetyAlarm(e.alarm(), now));
            case HubEvent.PassThroughReported e -> {
                Map<String, Object> values = e.values().isEmpty() ? sensorsFromPassThrough(tid, e) : e.values();
                update(ref, s -> s.withSensors(values, now));
            }
            case HubEvent.DriverReported e -> update(ref, s -> s.withDriver(e.driver(), now));
            // 补发的是历史数据，不能盖掉最新状态（和补传位置一样只记活跃时间）
            case HubEvent.EnergyReported e -> update(ref, s -> e.reissue() ? s.touch(now) : s.withEnergy(e.data(), now));
            default -> {
                // 其余事件不影响影子
            }
        }
        if (log.isTraceEnabled()) {
            log.trace("影子更新 {} {}", tid, event.type());
        }
    }

    private void update(DeviceRef ref, UnaryOperator<DeviceShadow> change) {
        String tid = ref.terminalId();
        DeviceShadow next = shadows.compute(tid, (k, old) ->
                change.apply((old == null ? DeviceShadow.empty(ref) : old).withDevice(ref)));
        index(next);
        dirty.add(tid);
    }

    private void index(DeviceShadow s) {
        Long vehicleId = s.device().vehicleId();
        // 换绑后旧车辆的索引里会残留终端号，ofVehicle 读的时候按影子当前的车辆再过滤一次
        if (vehicleId != null) {
            byVehicle.computeIfAbsent(vehicleId, k -> ConcurrentHashMap.newKeySet()).add(s.terminalId());
        }
    }

    private Map<String, Object> sensorsFromPassThrough(String tid, HubEvent.PassThroughReported e) {
        List<SensorField> fields = sensorTemplates.fieldsForModel(directory.entry(tid).modelId());
        byte[] data = fields.isEmpty() ? null : SensorParser.fromHex(e.payloadHex());
        return data == null ? Map.of() : SensorParser.parse(fields, SensorField.Source.PASS_THROUGH, e.passThroughType(), data);
    }

    /** 位置附加信息里的自定义项：按模板里 EXTRA 来源的字段解析。 */
    private Map<String, Object> sensorsFromExtras(String tid, Position p) {
        if (p.extras().isEmpty()) {
            return Map.of();
        }
        List<SensorField> fields = sensorTemplates.fieldsForModel(directory.entry(tid).modelId());
        if (fields.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> out = new HashMap<>();
        fields.stream().filter(f -> f.source() == SensorField.Source.EXTRA).map(SensorField::selector).distinct()
                .forEach(id -> {
                    Object raw = extra(p.extras(), id);
                    switch (raw) {
                        case null -> {
                        }
                        case byte[] bytes -> out.putAll(SensorParser.parse(fields, SensorField.Source.EXTRA, id, bytes));
                        case Number n -> out.putAll(SensorParser.parseNumber(fields, id, n));
                        case String hex -> {
                            byte[] bytes = SensorParser.fromHex(hex);
                            if (bytes != null) {
                                out.putAll(SensorParser.parse(fields, SensorField.Source.EXTRA, id, bytes));
                            }
                        }
                        default -> {
                        }
                    }
                });
        return out;
    }

    /** 附加信息的键是 ID 的十六进制，大小写、位数不同的实现都兼容。 */
    private static Object extra(Map<String, Object> extras, int id) {
        return Stream.of("0x%02X".formatted(id), "0x%02x".formatted(id), "0x%X".formatted(id), "0x%x".formatted(id),
                        Integer.toString(id))
                .map(extras::get).filter(Objects::nonNull).findFirst().orElse(null);
    }

    private void logOnline(DeviceRef ref, boolean online, String reason, String protocol, String address, Instant at) {
        OnlineLog l = new OnlineLog();
        l.setTerminalId(ref.terminalId());
        l.setVehicleId(ref.vehicleId());
        l.setOrgId(ref.orgId());
        l.setOnline(online);
        l.setReason(reason == null ? null : reason.substring(0, Math.min(reason.length(), 128)));
        l.setProtocol(protocol);
        l.setRemoteAddress(address);
        l.setOccurredAt(at);
        onlineLogs.offer(l);
    }

    // ---------------- 落库与恢复 ----------------

    /** 把有变化的影子批量写库。 */
    public void flush() {
        if (dirty.isEmpty()) {
            return;
        }
        List<DeviceShadow> batch = new ArrayList<>(dirty.size());
        for (var it = dirty.iterator(); it.hasNext(); ) {
            String tid = it.next();
            it.remove();
            DeviceShadow s = shadows.get(tid);
            if (s != null) {
                batch.add(s);
            }
        }
        try {
            store.save(batch);
        } catch (RuntimeException e) {
            // 写库失败：放回脏集合，下一轮重试
            batch.forEach(s -> dirty.add(s.terminalId()));
            log.warn("设备影子落库失败（{} 台），下次重试：{}", batch.size(), e.toString());
        }
    }

    void restore() {
        SessionRegistry registry = sessions.getIfAvailable();
        int count = 0;
        for (DeviceShadow s : store.loadAll()) {
            // 重启后在线状态以会话登记表为准（单机重启时全部离线，集群里接入节点没重启的仍在线）
            boolean online = registry != null && safeOnline(registry, s.terminalId());
            DeviceRef ref = directory.resolve(s.terminalId());
            DeviceShadow restored = s.withDevice(ref.registered() ? ref : s.device());
            if (restored.online() != online) {
                restored = restored.withOnline(online, clock.instant(), null, null);
            }
            shadows.put(restored.terminalId(), restored);
            index(restored);
            count++;
        }
        log.info("已恢复 {} 台终端的设备影子", count);
    }

    private static boolean safeOnline(SessionRegistry registry, String tid) {
        try {
            return registry.isOnline(tid);
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Override
    public void start() {
        try {
            restore();
        } catch (RuntimeException e) {
            log.warn("恢复设备影子失败，从空状态开始：{}", e.toString());
        }
        var cfg = props.getShadow();
        subscription = bus.subscribe(new EventBus.Spec("platform-shadow", TYPES, cfg.getQueueCapacity(),
                EventBus.Overflow.DROP_NEWEST, cfg.getPartitions(), 1), this::onEvent);
        long interval = cfg.getFlushInterval().toMillis();
        flusher = Executors.newSingleThreadScheduledExecutor(
                Thread.ofVirtual().name("vh-shadow-flush").factory());
        flusher.scheduleWithFixedDelay(this::flushQuietly, interval, interval, TimeUnit.MILLISECONDS);
        running = true;
    }

    private void flushQuietly() {
        try {
            flush();
        } catch (RuntimeException e) {
            log.warn("设备影子落库异常：{}", e.toString());
        }
    }

    @Override
    public void stop() {
        running = false;
        if (subscription != null) {
            subscription.close(Duration.ofSeconds(5));
        }
        if (flusher != null) {
            flusher.shutdown();
        }
        flushQuietly();
        onlineLogs.close();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** 晚于数据源、早于 Web 服务器启动；停机时先于数据源关闭，最后一轮落库还能写进去。 */
    @Override
    public int getPhase() {
        return 0;
    }
}

package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.platform.PlatformProperties;
import io.github.xiaowuiot.vehicle.platform.device.CachedDeviceDirectory;
import io.github.xiaowuiot.vehicle.platform.shadow.DeviceShadow;
import io.github.xiaowuiot.vehicle.platform.shadow.ShadowService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 报警引擎：订阅总线（位置、主动安全、新能源、上下线），交给 {@link AlarmProcessor} 判断，
 * 产生 / 结束时立刻在总线上发布 {@code AlarmRaised} / {@code AlarmClosed}（WebSocket、推送、通知都靠它），
 * 记录异步批量落库。
 * <p>
 * 性能：判断全在内存（规则按车辆编译缓存、围栏走空间索引、车辆限速有内存副本），上行链路上不查库；
 * 按终端号分区并行，同一终端严格有序。另有一个定时任务做离线超时、主动安全自动结束和规则兜底刷新。
 */
@Slf4j
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
public class AlarmEngine implements SmartLifecycle {

    /** 32960 / HJ 1239 的补发数据命令字，补发的报警不参与实时判断 */
    private static final int ENERGY_REISSUE = 0x03;

    private final EventBus bus;
    private final RuleBook ruleBook;
    private final CachedDeviceDirectory directory;
    private final ShadowService shadows;
    private final PlatformProperties props;
    private final Clock clock;
    private final AlarmStore store;
    private final AlarmProcessor processor;
    private volatile EventBus.Subscription subscription;
    private volatile ScheduledExecutorService ticker;
    private volatile boolean running;

    public AlarmEngine(EventBus bus, RuleBook ruleBook, SpeedLimits speedLimits, CachedDeviceDirectory directory,
                       ShadowService shadows, PlatformProperties props, Clock clock, ZoneId zone, JdbcTemplate jdbc,
                       TransactionTemplate tx) {
        this.bus = bus;
        this.ruleBook = ruleBook;
        this.directory = directory;
        this.shadows = shadows;
        this.props = props;
        this.clock = clock;
        var cfg = props.getAlarm();
        this.store = new AlarmStore(jdbc, tx, cfg.getQueueCapacity(), cfg.getWriteBatchSize(), cfg.getWriteLinger());
        this.processor = new AlarmProcessor(ruleBook::rulesFor, speedLimits::of, this::isPrimary, new Publisher(),
                new AlarmProcessor.Settings(cfg.getOverspeedHysteresis(), cfg.getProgressInterval(),
                        cfg.getSafetyAutoClose()), zone);
    }

    public AlarmProcessor processor() {
        return processor;
    }

    public AlarmStore store() {
        return store;
    }

    /** 产生 / 更新 / 结束：入库队列 + 发布总线事件，都不阻塞。 */
    private final class Publisher implements AlarmProcessor.Sink {
        @Override
        public void raised(OpenAlarm a) {
            store.inserted(a);
            bus.publish(new HubEvent.AlarmRaised(a.info(), clock.instant()));
            log.debug("{} 报警产生：{} {}", a.getDevice().displayName(), a.getType().code(), a.getDetail());
        }

        @Override
        public void progressed(OpenAlarm a) {
            store.updated(a);
        }

        @Override
        public void closed(OpenAlarm a) {
            store.updated(a);
            bus.publish(new HubEvent.AlarmClosed(a.info(), clock.instant()));
        }
    }

    void onBatch(List<HubEvent> events) {
        for (HubEvent e : events) {
            try {
                onEvent(e);
            } catch (RuntimeException ex) {
                // 一条坏数据不影响同批的其他事件
                log.warn("报警判断出错 {} {}：{}", e.device().terminalId(), e.type(), ex.toString());
            }
        }
    }

    private void onEvent(HubEvent event) {
        DeviceRef ref = event.device();
        if (!ref.registered()) {
            return;
        }
        switch (event) {
            case HubEvent.LocationReported e when !e.replay() ->
                    processor.onLocation(ref, e.position(), e.occurredAt());
            case HubEvent.SafetyAlarmReported e -> processor.onSafetyAlarm(ref, e.alarm(), e.position(), e.occurredAt());
            case HubEvent.EnergyReported e when e.command() != ENERGY_REISSUE ->
                    processor.onEnergy(ref, e.data(), e.collectedAt() != null ? e.collectedAt() : e.occurredAt());
            case HubEvent.DeviceDisconnected e -> processor.onOffline(ref, e.occurredAt());
            case HubEvent.DeviceConnected e -> processor.onOnline(ref, e.occurredAt());
            default -> {
                // 补传位置、补发数据不参与实时报警
            }
        }
    }

    /** 一车多终端（定位终端 + T-Box）时只让主终端跑平台规则，避免同一辆车报两次超速。 */
    private boolean isPrimary(DeviceRef ref) {
        if (ref.vehicleId() == null) {
            return false;
        }
        return directory.findByVehicle(ref.vehicleId()).map(d -> d.terminalId().equals(ref.terminalId()))
                .orElse(true);
    }

    /** 定时检查：离线超时、离线报警兜底结束、重启恢复后离线终端的报警结束、主动安全自动结束。 */
    void tick() {
        Instant now = clock.instant();
        for (DeviceShadow s : shadows.all()) {
            DeviceRef ref = s.device();
            try {
                if (s.online()) {
                    if (ref.vehicleId() != null) {
                        processor.checkOnline(ref, now);
                    }
                } else if (s.onlineChangedAt() != null) {
                    processor.closeWhileOffline(ref, s.onlineChangedAt());
                    if (ref.vehicleId() != null) {
                        processor.checkOffline(ref, s.onlineChangedAt(), s.position(), now);
                    }
                }
            } catch (RuntimeException e) {
                log.warn("离线检查出错 {}：{}", ref.terminalId(), e.toString());
            }
        }
        processor.closeStale(now);
    }

    @Override
    public void start() {
        try {
            ruleBook.rebuild();
        } catch (RuntimeException e) {
            log.warn("编译报警规则失败，先按无规则运行：{}", e.toString());
        }
        try {
            List<OpenAlarm> open = store.loadOpen();
            processor.restore(open);
            if (!open.isEmpty()) {
                log.info("恢复 {} 条未结束的报警", open.size());
            }
        } catch (RuntimeException e) {
            log.warn("恢复未结束的报警失败：{}", e.toString());
        }
        var cfg = props.getAlarm();
        subscription = bus.subscribeBatch(new EventBus.Spec("platform-alarm",
                EnumSet.of(EventType.LOCATION, EventType.SAFETY_ALARM, EventType.ENERGY, EventType.DEVICE_OFFLINE,
                        EventType.DEVICE_ONLINE), cfg.getQueueCapacity(), EventBus.Overflow.DROP_NEWEST,
                cfg.getPartitions(), 256), this::onBatch);
        ticker = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("vh-alarm-tick").factory());
        long tick = cfg.getTickInterval().toMillis();
        ticker.scheduleWithFixedDelay(quietly("报警定时检查", this::tick), tick, tick, TimeUnit.MILLISECONDS);
        long refresh = cfg.getRuleRefreshInterval().toMillis();
        ticker.scheduleWithFixedDelay(quietly("规则刷新", ruleBook::rebuildQuietly), refresh, refresh,
                TimeUnit.MILLISECONDS);
        running = true;
        log.info("报警引擎已启动：{} 条规则，{} 个围栏，{} 条未结束报警", ruleBook.ruleCount(), ruleBook.fenceCount(),
                processor.openCount());
    }

    private static Runnable quietly(String what, Runnable task) {
        return () -> {
            try {
                task.run();
            } catch (RuntimeException e) {
                log.warn("{}失败：{}", what, e.toString());
            }
        };
    }

    @Override
    public void stop() {
        running = false;
        if (subscription != null) {
            subscription.close(Duration.ofSeconds(5));
        }
        if (ticker != null) {
            ticker.shutdownNow();
        }
        store.close();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return 0;
    }

    @Override
    public String toString() {
        return "AlarmEngine[" + Objects.toString(subscription == null ? null : subscription.stats()) + "]";
    }
}

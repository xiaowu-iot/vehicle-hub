package io.github.xiaowuiot.vehicle.platform.track;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.platform.PlatformProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.LongAdder;

/**
 * 轨迹写入：批量订阅位置事件（含盲区补传），攒批写进 {@link TrackStore}。
 * <p>
 * 总线队列就是缓冲区：写库慢了先在队列里排着，队列满了丢新点并计数（保住已排队的连续数据）。
 * 写库失败按退避重试几次，仍失败丢弃这一批并记日志，不能让一次数据库抖动卡死整条链路。
 */
@Slf4j
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
public class TrackWriter implements SmartLifecycle {

    private static final int MAX_ATTEMPTS = 3;

    private final EventBus bus;
    private final TrackStore store;
    private final PlatformProperties props;
    private final Clock clock;
    private final LongAdder written = new LongAdder();
    private final LongAdder dropped = new LongAdder();
    private volatile EventBus.Subscription subscription;

    public TrackWriter(EventBus bus, TrackStore store, PlatformProperties props, Clock clock) {
        this.bus = bus;
        this.store = store;
        this.props = props;
        this.clock = clock;
    }

    void onBatch(List<HubEvent> events) throws InterruptedException {
        List<TrackPoint> points = new ArrayList<>(events.size());
        for (HubEvent e : events) {
            if (e instanceof HubEvent.LocationReported l) {
                TrackPoint p = toPoint(l, props.getTrack().isStoreExtras());
                if (p != null) {
                    points.add(p);
                }
            }
        }
        if (points.isEmpty()) {
            return;
        }
        for (int attempt = 1; ; attempt++) {
            try {
                store.append(points);
                written.add(points.size());
                return;
            } catch (RuntimeException e) {
                if (attempt >= MAX_ATTEMPTS) {
                    dropped.add(points.size());
                    log.warn("写入轨迹失败，丢弃 {} 个点：{}", points.size(), e.toString());
                    return;
                }
                Thread.sleep(500L * attempt);
            }
        }
    }

    static TrackPoint toPoint(HubEvent.LocationReported l) {
        return toPoint(l, true);
    }

    /**
     * 没绑车的终端、没有定位时间或坐标为 0 的点不入库。
     *
     * @param withExtras 是否带上附加信息（油量、信号、卫星数、其余附加信息）
     */
    static TrackPoint toPoint(HubEvent.LocationReported l, boolean withExtras) {
        Position p = l.position();
        Long vehicleId = l.device().vehicleId();
        if (vehicleId == null || p.gpsTime() == null || (p.lng() == 0 && p.lat() == 0)) {
            return null;
        }
        return new TrackPoint(vehicleId, l.device().terminalId(), p.gpsTime(), l.occurredAt(), p.lng(), p.lat(),
                p.altitude(), p.speed(), p.direction(), p.mileage(), p.alarmFlags(), p.statusFlags(), l.replay(),
                withExtras ? new PointExtras(p.fuel(), p.recorderSpeed(), p.signal(), p.satellites(), p.extras())
                        : PointExtras.NONE);
    }

    public long written() {
        return written.sum();
    }

    public long dropped() {
        return dropped.sum();
    }

    /** 每天凌晨删除超过保留期的轨迹表。 */
    @Scheduled(cron = "0 10 3 * * *")
    public void purge() {
        YearMonth keepFrom = YearMonth.from(clock.instant().atOffset(ZoneOffset.UTC))
                .minusMonths(props.getTrack().getRetentionMonths() - 1L);
        try {
            store.purgeBefore(keepFrom);
        } catch (RuntimeException e) {
            log.warn("清理过期轨迹失败：{}", e.toString());
        }
    }

    @Override
    public void start() {
        var cfg = props.getTrack();
        subscription = bus.subscribeBatch(new EventBus.Spec("platform-track", Set.of(EventType.LOCATION),
                cfg.getQueueCapacity(), EventBus.Overflow.DROP_NEWEST, cfg.getWriterPartitions(), cfg.getBatchSize()),
                this::onBatch);
    }

    @Override
    public void stop() {
        EventBus.Subscription s = subscription;
        subscription = null;
        if (s != null) {
            s.close(Duration.ofSeconds(10));
        }
    }

    @Override
    public boolean isRunning() {
        return subscription != null;
    }

    @Override
    public int getPhase() {
        return 0;
    }
}

package io.github.xiaowuiot.vehicle.ai.assist.alarm;

import io.github.xiaowuiot.vehicle.ai.AiGate;
import io.github.xiaowuiot.vehicle.core.common.Ids;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.model.AlarmInfo;
import io.github.xiaowuiot.vehicle.platform.common.DbTimes;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Predicate;

/**
 * 平台报警的旁路视图：订阅总线上的 AlarmRaised / AlarmClosed / AlarmHandled（报警规则引擎由平台另行实现，这里不依赖它的类）。
 * <ul>
 *   <li>最近的报警事件留在内存，给 Agent 的报警查询工具和运维巡检用</li>
 *   <li>按天、类型、级别、组织聚合计数，每分钟增量落库，给安全日报用（数字由平台算，不交给模型）</li>
 * </ul>
 */
@Slf4j
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
public class AlarmFeed implements SmartLifecycle {

    private static final int RECENT_MAX = 2000;

    private final EventBus bus;
    private final AiGate gate;
    private final JdbcTemplate jdbc;
    private final ZoneId zone;
    private final Clock clock;
    private final ConcurrentLinkedDeque<AlarmEntry> recent = new ConcurrentLinkedDeque<>();
    private final AtomicInteger recentSize = new AtomicInteger();
    private final Map<DailyKey, Counter> counters = new ConcurrentHashMap<>();
    private volatile EventBus.Subscription subscription;

    public AlarmFeed(EventBus bus, AiGate gate, JdbcTemplate jdbc, ZoneId zone, Clock clock) {
        this.bus = bus;
        this.gate = gate;
        this.jdbc = jdbc;
        this.zone = zone;
        this.clock = clock;
    }

    /**
     * 一条报警事件。
     *
     * @param state RAISED / CLOSED / HANDLED
     */
    public record AlarmEntry(long alarmId, String terminalId, Long vehicleId, String plateNo, Long orgId, String source,
                             String type, String typeName, int level, Instant startedAt, Instant endedAt, String state,
                             String result, Instant at) {
    }

    /** 按天聚合的一行。 */
    public record DailyRow(String day, String source, String type, String typeName, int level, long orgId, int raised,
                           int handled) {
    }

    private record DailyKey(String day, String source, String type, int level, long orgId) {
    }

    private static final class Counter {
        final String typeName;
        final LongAdder raised = new LongAdder();
        final LongAdder handled = new LongAdder();

        Counter(String typeName) {
            this.typeName = typeName;
        }
    }

    // ---------------- 订阅 ----------------

    void onEvent(HubEvent event) {
        if (!(event instanceof HubEvent.PlatformEvent pe)) {
            return;
        }
        AlarmInfo a = pe.alarm();
        String state = switch (pe) {
            case HubEvent.AlarmRaised r -> "RAISED";
            case HubEvent.AlarmClosed c -> "CLOSED";
            case HubEvent.AlarmHandled h -> "HANDLED";
        };
        String result = pe instanceof HubEvent.AlarmHandled h ? h.result() : null;
        DeviceRef d = a.device();
        remember(new AlarmEntry(a.alarmId(), d.terminalId(), d.vehicleId(), d.plateNo(), d.orgId(),
                a.source() == null ? "PLATFORM" : a.source().name(), a.type(), a.typeName(), a.level(), a.startedAt(),
                a.endedAt(), state, result, pe.occurredAt()));
        if (!"CLOSED".equals(state)) {
            Instant at = "RAISED".equals(state) && a.startedAt() != null ? a.startedAt() : pe.occurredAt();
            DailyKey key = new DailyKey(LocalDate.ofInstant(at, zone).toString(),
                    a.source() == null ? "PLATFORM" : a.source().name(), a.type() == null ? "UNKNOWN" : a.type(), a.level(),
                    d.orgId() == null ? 0 : d.orgId());
            Counter c = counters.computeIfAbsent(key, k -> new Counter(a.typeName()));
            (state.equals("RAISED") ? c.raised : c.handled).increment();
        }
    }

    private void remember(AlarmEntry e) {
        recent.addFirst(e);
        if (recentSize.incrementAndGet() > RECENT_MAX) {
            if (recent.pollLast() != null) {
                recentSize.decrementAndGet();
            }
        }
    }

    /** 最近的报警事件（新的在前），按过滤条件取前 limit 条。 */
    public List<AlarmEntry> recent(Predicate<AlarmEntry> filter, int limit) {
        List<AlarmEntry> out = new ArrayList<>();
        for (Iterator<AlarmEntry> it = recent.iterator(); it.hasNext() && out.size() < limit; ) {
            AlarmEntry e = it.next();
            if (filter.test(e)) {
                out.add(e);
            }
        }
        return out;
    }

    /** 和某次主动安全报警对应的平台报警（同一终端、时间相近），复核时用来判断级别。 */
    public List<AlarmEntry> near(String terminalId, Instant at, long toleranceSeconds) {
        return recent(e -> e.terminalId().equals(terminalId) && e.startedAt() != null && at != null
                && Math.abs(e.startedAt().getEpochSecond() - at.getEpochSecond()) <= toleranceSeconds, 20);
    }

    // ---------------- 按天聚合 ----------------

    /** 增量落库：先 update，没有行再 insert；集群下两个节点同时 insert 时撞唯一索引，改走 update。 */
    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void flush() {
        if (counters.isEmpty()) {
            return;
        }
        Instant now = clock.instant();
        for (var e : counters.entrySet()) {
            DailyKey k = e.getKey();
            Counter c = e.getValue();
            long raised = c.raised.sumThenReset();
            long handled = c.handled.sumThenReset();
            if (raised == 0 && handled == 0) {
                counters.remove(k, c);
                restoreIfRaced(k, c);
                continue;
            }
            try {
                upsert(k, c.typeName, (int) raised, (int) handled, now);
            } catch (RuntimeException ex) {
                // 写库失败把数加回去，下次再试
                c.raised.add(raised);
                c.handled.add(handled);
                log.warn("报警日统计落库失败：{}", ex.toString());
                return;
            }
        }
    }

    /**
     * 事件线程可能在移除前拿到了这个计数器、移除后才加数：这些数不能丢，放回表里（表里已有新计数器就并过去），下轮再写。
     */
    private void restoreIfRaced(DailyKey k, Counter removed) {
        if (removed.raised.sum() == 0 && removed.handled.sum() == 0) {
            return;
        }
        Counter current = counters.putIfAbsent(k, removed);
        if (current != null && current != removed) {
            current.raised.add(removed.raised.sumThenReset());
            current.handled.add(removed.handled.sumThenReset());
        }
    }

    private void upsert(DailyKey k, String typeName, int raised, int handled, Instant now) {
        String update = "UPDATE vh_ai_alarm_daily SET raised = raised + ?, handled = handled + ?, updated_at = ?, "
                + "version = version + 1 WHERE stat_day = ? AND source = ? AND alarm_type = ? AND alarm_level = ? AND org_id = ?";
        Object[] args = {raised, handled, DbTimes.toDb(now), k.day(), k.source(), k.type(), k.level(), k.orgId()};
        if (jdbc.update(update, args) > 0) {
            return;
        }
        try {
            jdbc.update("INSERT INTO vh_ai_alarm_daily (id, stat_day, source, alarm_type, type_name, alarm_level, org_id, "
                            + "raised, handled, created_at, updated_at, version) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)",
                    Ids.next(), k.day(), k.source(), k.type(), abbreviate(typeName), k.level(), k.orgId(), raised, handled,
                    DbTimes.toDb(now), DbTimes.toDb(now));
        } catch (DuplicateKeyException e) {
            jdbc.update(update, args);
        }
    }

    public List<DailyRow> daily(LocalDate from, LocalDate to, Predicate<Long> orgFilter) {
        return jdbc.query("SELECT stat_day, source, alarm_type, type_name, alarm_level, org_id, raised, handled "
                                + "FROM vh_ai_alarm_daily WHERE stat_day >= ? AND stat_day <= ?",
                        (rs, i) -> new DailyRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                                rs.getInt(5), rs.getLong(6), rs.getInt(7), rs.getInt(8)), from.toString(), to.toString())
                .stream().filter(r -> orgFilter.test(r.orgId() == 0 ? null : r.orgId()))
                .sorted(Comparator.comparing(DailyRow::day)).toList();
    }

    private static String abbreviate(String s) {
        return s == null || s.length() <= 64 ? s : s.substring(0, 64);
    }

    // ---------------- 生命周期 ----------------

    @Override
    public void start() {
        if (gate.enabled()) {
            subscription = bus.subscribe(EventBus.Spec.of("ai-alarm-feed", EventType.ALARM_RAISED, EventType.ALARM_CLOSED,
                    EventType.ALARM_HANDLED).capacity(10_000), this::onEvent);
        }
    }

    @Override
    public void stop() {
        EventBus.Subscription s = subscription;
        subscription = null;
        if (s != null) {
            s.close();
        }
        flush();
    }

    @Override
    public boolean isRunning() {
        return subscription != null;
    }
}

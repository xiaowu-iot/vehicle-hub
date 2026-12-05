package io.github.xiaowuiot.vehicle.platform.report;

import io.github.xiaowuiot.vehicle.core.common.Ids;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.PlatformProperties;
import io.github.xiaowuiot.vehicle.platform.common.DbTimes;
import io.github.xiaowuiot.vehicle.platform.monitor.VehicleIndex;
import io.github.xiaowuiot.vehicle.platform.track.TrackPoint;
import io.github.xiaowuiot.vehicle.platform.track.TrackStore;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashSet;
import java.util.Set;
import java.util.Optional;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 日统计汇总：每天凌晨算前一天，也可以补算历史某天（某辆车或全部）。
 * <p>
 * 报警计数、上下线记录按天一次性查出来（各一条 SQL），轨迹按车查（按月分表的主键正好是车辆 + 时间），
 * 多辆车并行（虚拟线程 + 信号量限流，不把数据库压垮）。结果先删后插，重复补算是幂等的。
 */
@Slf4j
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
public class DailyStatService {

    private static final String INSERT = """
            INSERT INTO vh_daily_stat (id, stat_date, vehicle_id, org_id, plate_no, mileage_km, drive_seconds,
                online_seconds, max_speed, avg_speed, point_count, stop_count, stop_seconds, alarm_count, alarm_counts,
                first_at, last_at, created_at, updated_at, version)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)""";

    private final VehicleIndex vehicles;
    private final TrackStore tracks;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final PlatformProperties props;
    private final Clock clock;
    private final ZoneId zone;
    private final AtomicBoolean running = new AtomicBoolean();

    public DailyStatService(VehicleIndex vehicles, TrackStore tracks, JdbcTemplate jdbc, TransactionTemplate tx,
                            JsonMapper json, PlatformProperties props, Clock clock, ZoneId zone) {
        this.vehicles = vehicles;
        this.tracks = tracks;
        this.jdbc = jdbc;
        this.tx = tx;
        this.json = json;
        this.props = props;
        this.clock = clock;
        this.zone = zone;
    }

    public record RunResult(LocalDate date, int vehicles, int rows, long millis) {
    }

    @Scheduled(cron = "${vh.platform.report.daily-cron:0 20 0 * * *}", zone = "${vh.zone:Asia/Shanghai}")
    public void daily() {
        LocalDate yesterday = LocalDate.now(clock.withZone(zone)).minusDays(1);
        try {
            RunResult r = compute(yesterday, null);
            log.info("日统计完成：{}，{} 辆车，{} 行，耗时 {} ms", r.date(), r.vehicles(), r.rows(), r.millis());
        } catch (RuntimeException e) {
            log.error("日统计 {} 失败", yesterday, e);
        }
    }

    /**
     * 刷新今天的日统计，让首页趋势和大屏的今日里程白天也有数。正在算（凌晨任务或手动补算）时跳过这一轮。
     */
    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "${vh.platform.report.today-refresh-interval:PT10M}")
    public void refreshToday() {
        if (!props.getReport().isTodayRefresh() || running.get()) {
            return;
        }
        LocalDate today = LocalDate.now(clock.withZone(zone));
        try {
            RunResult r = compute(today, null);
            log.debug("刷新今天日统计：{} 辆车，{} 行，耗时 {} ms", r.vehicles(), r.rows(), r.millis());
        } catch (IllegalStateException e) {
            // 刚好和别的计算撞上，下一轮再算
        } catch (RuntimeException e) {
            log.warn("刷新今天日统计失败：{}", e.toString());
        }
    }

    /** 后台补算，立即返回；同一时间只跑一个。 */
    public boolean recomputeAsync(LocalDate date, Long vehicleId) {
        if (running.get()) {
            return false;
        }
        Thread.ofVirtual().name("vh-daily-stat").start(() -> {
            try {
                compute(date, vehicleId);
            } catch (RuntimeException e) {
                log.warn("补算日统计 {} 失败：{}", date, e.toString());
            }
        });
        return true;
    }

    public boolean running() {
        return running.get();
    }

    /**
     * 算某一天（业务时区）。
     *
     * @param vehicleId 只算这辆车；空表示全部车辆
     */
    public RunResult compute(LocalDate date, Long vehicleId) {
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("日统计正在计算中");
        }
        long begin = System.nanoTime();
        try {
            Instant start = date.atStartOfDay(zone).toInstant();
            Instant end = date.plusDays(1).atStartOfDay(zone).toInstant();
            Collection<VehicleIndex.VehicleBrief> targets = vehicleId == null ? vehicles.all()
                    : Optional.ofNullable(vehicles.get(vehicleId)).map(List::of).orElse(List.of());
            Map<Long, Map<String, Long>> alarms = alarmCounts(start, end, vehicleId);
            Map<Long, List<DailyStatCalculator.Interval>> online = onlineIntervals(start, end, vehicleId);
            var track = props.getTrack();
            var settings = new DailyStatCalculator.Settings(props.getReport().getMaxPointGap(), track.getDriftSpeedKmh(),
                    track.getStopMinDuration(), track.getStopSpeedThreshold());
            List<Object[]> rows = new ArrayList<>();
            Semaphore permits = new Semaphore(Math.max(1, props.getReport().getParallelism()));
            try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
                List<Future<Object[]>> futures = new ArrayList<>(targets.size());
                for (VehicleIndex.VehicleBrief v : targets) {
                    futures.add(pool.submit(() -> {
                        permits.acquire();
                        try {
                            List<TrackPoint> points = tracks.query(v.id(), start, end.minusMillis(1),
                                    track.getMaxQueryPoints());
                            var result = DailyStatCalculator.compute(new DailyStatCalculator.Input(start, end, points,
                                    online.getOrDefault(v.id(), List.of()), alarms.getOrDefault(v.id(), Map.of())),
                                    settings);
                            return result.empty() ? null : row(date, v, result);
                        } finally {
                            permits.release();
                        }
                    }));
                }
                for (Future<Object[]> f : futures) {
                    try {
                        Object[] row = f.get();
                        if (row != null) {
                            rows.add(row);
                        }
                    } catch (Exception e) {
                        log.warn("日统计单车计算失败：{}", e.toString());
                    }
                }
            }
            tx.executeWithoutResult(s -> {
                if (vehicleId == null) {
                    jdbc.update("DELETE FROM vh_daily_stat WHERE stat_date = ?", date.toString());
                } else {
                    jdbc.update("DELETE FROM vh_daily_stat WHERE stat_date = ? AND vehicle_id = ?", date.toString(),
                            vehicleId);
                }
                for (int i = 0; i < rows.size(); i += 500) {
                    jdbc.batchUpdate(INSERT, rows.subList(i, Math.min(rows.size(), i + 500)));
                }
            });
            return new RunResult(date, targets.size(), rows.size(), (System.nanoTime() - begin) / 1_000_000);
        } finally {
            running.set(false);
        }
    }

    private Object[] row(LocalDate date, VehicleIndex.VehicleBrief v, DailyStatCalculator.Result r) {
        Object now = DbTimes.toDb(clock.instant());
        return new Object[]{Ids.next(), date.toString(), v.id(), v.orgId(), v.plateNo(), r.mileageKm(),
                r.driveSeconds(), r.onlineSeconds(), r.maxSpeed(), r.avgSpeed(), r.pointCount(), r.stopCount(),
                r.stopSeconds(), r.alarmCount(), r.alarms().isEmpty() ? null : json.writeValueAsString(r.alarms()),
                DbTimes.toDb(r.firstAt()), DbTimes.toDb(r.lastAt()), now, now};
    }

    private Map<Long, Map<String, Long>> alarmCounts(Instant start, Instant end, Long vehicleId) {
        Map<Long, Map<String, Long>> out = new HashMap<>();
        String sql = "SELECT vehicle_id, alarm_type, COUNT(*) FROM vh_alarm WHERE started_at >= ? AND started_at < ? "
                + (vehicleId == null ? "AND vehicle_id IS NOT NULL" : "AND vehicle_id = ?")
                + " GROUP BY vehicle_id, alarm_type";
        Object[] args = vehicleId == null ? new Object[]{DbTimes.toDb(start), DbTimes.toDb(end)}
                : new Object[]{DbTimes.toDb(start), DbTimes.toDb(end), vehicleId};
        jdbc.query(sql, rs -> {
            out.computeIfAbsent(rs.getLong(1), k -> new HashMap<>()).put(rs.getString(2), rs.getLong(3));
        }, args);
        return out;
    }

    /**
     * 上下线记录 → 当天的在线区间。当天开始时的状态取当天之前最近的一条记录（往前最多找 30 天）。
     */
    private Map<Long, List<DailyStatCalculator.Interval>> onlineIntervals(Instant start, Instant end, Long vehicleId) {
        String vehicleCond = vehicleId == null ? "vehicle_id IS NOT NULL" : "vehicle_id = ?";
        Map<Long, Boolean> initial = new HashMap<>();
        List<Object> args = new ArrayList<>(List.of(DbTimes.toDb(start), DbTimes.toDb(start.minusSeconds(30L * 86400))));
        if (vehicleId != null) {
            args.add(vehicleId);
        }
        jdbc.query("SELECT l.vehicle_id, l.online FROM vh_online_log l JOIN (SELECT vehicle_id, MAX(occurred_at) t "
                + "FROM vh_online_log WHERE occurred_at < ? AND occurred_at >= ? AND " + vehicleCond
                + " GROUP BY vehicle_id) m ON l.vehicle_id = m.vehicle_id AND l.occurred_at = m.t", rs -> {
            initial.put(rs.getLong(1), rs.getBoolean(2));
        }, args.toArray());
        Map<Long, List<Object[]>> events = new HashMap<>();
        List<Object> args2 = new ArrayList<>(List.of(DbTimes.toDb(start), DbTimes.toDb(end)));
        if (vehicleId != null) {
            args2.add(vehicleId);
        }
        jdbc.query("SELECT vehicle_id, online, occurred_at FROM vh_online_log WHERE occurred_at >= ? AND occurred_at < ? "
                + "AND " + vehicleCond + " ORDER BY vehicle_id, occurred_at", rs -> {
            events.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>())
                    .add(new Object[]{rs.getBoolean(2), DbTimes.get(rs, "occurred_at")});
        }, args2.toArray());
        Instant limit = clock.instant().isBefore(end) ? clock.instant() : end;
        Map<Long, List<DailyStatCalculator.Interval>> out = new HashMap<>();
        Set<Long> ids = new HashSet<>(initial.keySet());
        ids.addAll(events.keySet());
        for (Long id : ids) {
            List<DailyStatCalculator.Interval> list = new ArrayList<>();
            boolean on = initial.getOrDefault(id, false);
            Instant cursor = start;
            for (Object[] e : events.getOrDefault(id, List.of())) {
                Instant at = (Instant) e[1];
                if (on) {
                    list.add(new DailyStatCalculator.Interval(cursor, at));
                }
                on = (Boolean) e[0];
                cursor = at;
            }
            if (on && limit.isAfter(cursor)) {
                list.add(new DailyStatCalculator.Interval(cursor, limit));
            }
            out.put(id, list);
        }
        return out;
    }
}

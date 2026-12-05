package io.github.xiaowuiot.vehicle.platform.screen;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.alarm.AlarmService;
import io.github.xiaowuiot.vehicle.platform.archive.MediaFile;
import io.github.xiaowuiot.vehicle.platform.archive.MediaFileRepository;
import io.github.xiaowuiot.vehicle.platform.archive.SafetyAlarmRecord;
import io.github.xiaowuiot.vehicle.platform.archive.SafetyAlarmRecordRepository;
import io.github.xiaowuiot.vehicle.platform.common.DataScope;
import io.github.xiaowuiot.vehicle.platform.common.DbTimes;
import io.github.xiaowuiot.vehicle.platform.common.SqlConditions;
import io.github.xiaowuiot.vehicle.platform.common.Specs;
import io.github.xiaowuiot.vehicle.platform.monitor.MonitorService;
import io.github.xiaowuiot.vehicle.platform.security.DataScopeResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * 监控大屏的统计：车辆状态、今日运营（里程、报警、处置）、报警分布、24 小时报警曲线、今日里程排行。
 * <p>
 * 都按当前用户的数据范围算。今日里程来自日统计表（{@code DailyStatService} 白天定时刷新今天的数据），
 * 所以会比实时略晚，{@link Today#mileageAt()} 是这份数据的计算时间。
 */
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class ScreenService {

    static final int TOP_VEHICLES = 5;
    static final int TOP_TYPES = 6;

    private final MonitorService monitor;
    private final AlarmService alarms;
    private final SafetyAlarmRecordRepository safetyAlarms;
    private final MediaFileRepository media;
    private final DataScopeResolver scopes;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final ZoneId zone;

    /**
     * @param alarms        今天产生的报警数
     * @param activeAlarms  今天产生、还没结束的
     * @param unhandled     今天产生、还没处置的
     * @param handleRate    处置率（0~100）
     * @param mileageAt     今日里程的计算时间，还没算过为空
     */
    public record Today(double mileageKm, long driveSeconds, int activeVehicles, long alarms, long activeAlarms,
                        long unhandled, double handleRate, long safetyAlarms, long media, Instant mileageAt) {
    }

    /** @param level 1 提示 2 一般 3 严重 4 紧急 */
    public record LevelCount(int level, long count) {
    }

    public record VehicleMileage(long vehicleId, String plateNo, double mileageKm, double maxSpeed) {
    }

    /** @param hourlyAlarms 今天每个小时（业务时区 0~23 点）产生的报警数 */
    public record ScreenStats(MonitorService.Summary vehicles, Today today, List<LevelCount> alarmLevels,
                              List<AlarmService.StatItem> alarmTypes, long[] hourlyAlarms,
                              List<VehicleMileage> topMileage, Instant generatedAt) {
    }

    public ScreenStats stats() {
        DataScope scope = scopes.current();
        Instant now = clock.instant();
        LocalDate day = LocalDate.ofInstant(now, zone);
        Instant start = day.atStartOfDay(zone).toInstant();
        var todayQuery = new AlarmService.AlarmQuery(null, null, null, null, null, null, null, null, null, start,
                null, null);

        AlarmService.AlarmStats byType = alarms.stats(todayQuery, AlarmService.GroupBy.TYPE);
        AlarmService.AlarmStats byLevel = alarms.stats(todayQuery, AlarmService.GroupBy.LEVEL);
        List<LevelCount> levels = new ArrayList<>(4);
        for (int level = 1; level <= 4; level++) {
            String key = String.valueOf(level);
            levels.add(new LevelCount(level, byLevel.items().stream().filter(i -> key.equals(i.key()))
                    .mapToLong(AlarmService.StatItem::count).sum()));
        }

        long safety = safetyAlarms.count(scope.<SafetyAlarmRecord>spec("orgId").and(Specs.between("occurredAt", start, null)));
        long mediaCount = media.count(scope.<MediaFile>spec("orgId").and(Specs.between("occurredAt", start, null)));

        SqlConditions d = new SqlConditions().scope(scope, "org_id").raw("stat_date = ?", day.toString());
        Object[] mileage = jdbc.query("SELECT COALESCE(SUM(mileage_km), 0), COALESCE(SUM(drive_seconds), 0), "
                + "SUM(CASE WHEN mileage_km > 0 THEN 1 ELSE 0 END), MAX(updated_at) FROM vh_daily_stat" + d.where(),
                rs -> rs.next() ? new Object[]{rs.getDouble(1), rs.getLong(2), rs.getInt(3),
                        DbTimes.fromDb(rs.getObject(4, LocalDateTime.class))} : null,
                d.args());
        List<VehicleMileage> top = jdbc.query("SELECT vehicle_id, plate_no, mileage_km, max_speed FROM vh_daily_stat"
                        + d.where() + " AND mileage_km > 0 ORDER BY mileage_km DESC LIMIT " + TOP_VEHICLES,
                (rs, n) -> new VehicleMileage(rs.getLong(1), rs.getString(2), round(rs.getDouble(3)),
                        round(rs.getDouble(4))), d.args());

        long total = byType.total();
        long handled = total - byType.unhandled();
        Instant at = mileage == null ? null : (Instant) mileage[3];
        Today today = new Today(mileage == null ? 0 : round((double) mileage[0]), mileage == null ? 0 : (long) mileage[1],
                mileage == null ? 0 : (int) mileage[2], total, byType.active(), byType.unhandled(),
                total == 0 ? 100 : round(handled * 100.0 / total), safety, mediaCount, at);
        List<AlarmService.StatItem> types = byType.items().stream().limit(TOP_TYPES).toList();
        return new ScreenStats(monitor.summary(null), today, levels, types, hourly(scope, start, now), top, now);
    }

    /** 按业务时区的小时分桶：先把 UTC 时间平移当天的时区偏移再取小时。 */
    private long[] hourly(DataScope scope, Instant start, Instant now) {
        int offset = zone.getRules().getOffset(now).getTotalSeconds();
        SqlConditions a = new SqlConditions().scope(scope, "org_id").raw("started_at >= ?", DbTimes.toDb(start));
        long[] out = new long[24];
        jdbc.query("SELECT HOUR(TIMESTAMPADD(SECOND, " + offset + ", started_at)) AS h, COUNT(*) FROM vh_alarm"
                + a.where() + " GROUP BY h", rs -> {
            int h = rs.getInt(1);
            if (h >= 0 && h < 24) {
                out[h] = rs.getLong(2);
            }
        }, a.args());
        return out;
    }

    private static double round(double v) {
        return Math.round(v * 10) / 10.0;
    }
}

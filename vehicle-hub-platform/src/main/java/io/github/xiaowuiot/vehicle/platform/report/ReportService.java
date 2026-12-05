package io.github.xiaowuiot.vehicle.platform.report;

import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.PlatformProperties;
import io.github.xiaowuiot.vehicle.platform.common.DataScope;
import io.github.xiaowuiot.vehicle.platform.common.DbTimes;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.github.xiaowuiot.vehicle.platform.common.PlatformError;
import io.github.xiaowuiot.vehicle.platform.common.SqlConditions;
import io.github.xiaowuiot.vehicle.platform.monitor.VehicleIndex;
import io.github.xiaowuiot.vehicle.platform.org.OrgHierarchy;
import io.github.xiaowuiot.vehicle.platform.security.DataScopeResolver;
import io.github.xiaowuiot.vehicle.platform.tabular.TabularExport;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.sql.SQLException;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 报表：基于日统计表做按车汇总（里程、在线率）、车辆日报，以及首页趋势。都按当前用户的数据范围过滤。
 */
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class ReportService {

    private static final TypeReference<Map<String, Long>> COUNTS = new TypeReference<>() {
    };

    private final JdbcTemplate jdbc;
    private final DataScopeResolver scopes;
    private final OrgHierarchy hierarchy;
    private final VehicleIndex vehicles;
    private final JsonMapper json;
    private final PlatformProperties props;
    private final Clock clock;
    private final ZoneId zone;

    /**
     * @param from    起始日期（含）
     * @param to      结束日期（含）
     * @param orgId   组织（含下级）
     */
    public record ReportQuery(@DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                              @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, Long orgId, Long vehicleId) {
    }

    /**
     * 按车汇总。
     *
     * @param activeDays 有数据的天数
     * @param onlineRate 在线时长 / 查询天数的总时长（0~1）
     */
    public record VehicleSummary(long vehicleId, String plateNo, Long orgId, double mileageKm, long driveSeconds,
                                 long onlineSeconds, double onlineRate, double maxSpeed, int alarmCount, int stopCount,
                                 int activeDays) {
    }

    /** 车队某天的在线率：当天上过线的车辆 / 当前车辆总数。 */
    public record DayOnline(LocalDate date, int onlineVehicles, int totalVehicles, double rate, double mileageKm) {
    }

    public record DailyRow(LocalDate date, long vehicleId, String plateNo, Long orgId, double mileageKm,
                           long driveSeconds, long onlineSeconds, double maxSpeed, double avgSpeed, int pointCount,
                           int stopCount, long stopSeconds, int alarmCount, Map<String, Long> alarmCounts,
                           Instant firstAt, Instant lastAt) {
    }

    /**
     * 首页趋势（每天一个点）。
     *
     * @param mileageKm      当天总里程（来自日统计，今天的要明天凌晨才有）
     * @param onlineVehicles 当天上过线的车辆数（同上）
     * @param alarms         当天产生的报警数（实时）
     */
    public record TrendPoint(LocalDate date, double mileageKm, long driveSeconds, int onlineVehicles, long alarms) {
    }

    // ---------------- 按车汇总 ----------------

    public PageResult<VehicleSummary> summary(ReportQuery q, PageQuery page) {
        Range r = range(q);
        SqlConditions c = conditions(q, r, scopes.current());
        long total = jdbc.queryForObject("SELECT COUNT(DISTINCT vehicle_id) FROM vh_daily_stat" + c.where(), Long.class,
                c.args());
        List<VehicleSummary> items = jdbc.query(SUMMARY_SQL + c.where()
                        + " GROUP BY vehicle_id ORDER BY SUM(mileage_km) DESC, vehicle_id LIMIT ? OFFSET ?",
                (rs, n) -> summaryRow(rs, r.days()), c.args(page.size(), page.offset()));
        return new PageResult<>(items, total, page.page(), page.size());
    }

    public List<VehicleSummary> summaryAll(ReportQuery q, DataScope scope) {
        Range r = range(q);
        SqlConditions c = conditions(q, r, scope);
        return jdbc.query(SUMMARY_SQL + c.where() + " GROUP BY vehicle_id ORDER BY SUM(mileage_km) DESC, vehicle_id",
                (rs, n) -> summaryRow(rs, r.days()), c.args());
    }

    private static final String SUMMARY_SQL = "SELECT vehicle_id, MAX(plate_no) AS plate_no, MAX(org_id) AS org_id, "
            + "SUM(mileage_km) AS mileage, SUM(drive_seconds) AS drive, SUM(online_seconds) AS online, "
            + "MAX(max_speed) AS max_speed, SUM(alarm_count) AS alarms, SUM(stop_count) AS stops, COUNT(*) AS days "
            + "FROM vh_daily_stat";

    private static VehicleSummary summaryRow(ResultSet rs, long days) throws SQLException {
        long online = rs.getLong("online");
        long orgId = rs.getLong("org_id");
        return new VehicleSummary(rs.getLong("vehicle_id"), rs.getString("plate_no"), rs.wasNull() ? null : orgId,
                round(rs.getDouble("mileage")), rs.getLong("drive"), online,
                round4(online / (days * 86400.0)), rs.getDouble("max_speed"), rs.getInt("alarms"), rs.getInt("stops"),
                rs.getInt("days"));
    }

    /** 车队每天的在线率和里程（在线率分母是当前范围内的车辆数）。 */
    public List<DayOnline> dailyOnline(ReportQuery q) {
        Range r = range(q);
        SqlConditions c = conditions(q, r, scopes.current());
        Map<String, Object[]> byDay = new LinkedHashMap<>();
        jdbc.query("SELECT stat_date, SUM(CASE WHEN online_seconds > 0 THEN 1 ELSE 0 END), SUM(mileage_km) "
                + "FROM vh_daily_stat" + c.where() + " GROUP BY stat_date", rs -> {
            byDay.put(rs.getString(1), new Object[]{rs.getInt(2), rs.getDouble(3)});
        }, c.args());
        int total = q.vehicleId() != null ? 1 : vehicleCount(q.orgId());
        List<DayOnline> out = new ArrayList<>();
        for (LocalDate d = r.from(); !d.isAfter(r.to()); d = d.plusDays(1)) {
            Object[] v = byDay.get(d.toString());
            int online = v == null ? 0 : (int) v[0];
            out.add(new DayOnline(d, online, total, total == 0 ? 0 : round4((double) online / total),
                    v == null ? 0 : round((double) v[1])));
        }
        return out;
    }

    // ---------------- 车辆日报 ----------------

    public PageResult<DailyRow> daily(ReportQuery q, PageQuery page) {
        Range r = range(q);
        SqlConditions c = conditions(q, r, scopes.current());
        long total = jdbc.queryForObject("SELECT COUNT(*) FROM vh_daily_stat" + c.where(), Long.class, c.args());
        List<DailyRow> items = jdbc.query("SELECT * FROM vh_daily_stat" + c.where()
                        + " ORDER BY stat_date DESC, vehicle_id LIMIT ? OFFSET ?", (rs, n) -> dailyRow(rs),
                c.args(page.size(), page.offset()));
        return new PageResult<>(items, total, page.page(), page.size());
    }

    /** 日报导出数据源：按 id 键集分页，数据范围在请求线程里先算好。 */
    public Consumer<Consumer<DailyRow>> dailySource(ReportQuery q, DataScope scope) {
        Range r = range(q);
        return sink -> {
            long cursor = Long.MIN_VALUE;
            while (true) {
                SqlConditions c = conditions(q, r, scope).raw("id > ?", cursor);
                List<Object[]> batch = jdbc.query("SELECT * FROM vh_daily_stat" + c.where()
                        + " ORDER BY id LIMIT 1000", (rs, n) -> new Object[]{rs.getLong("id"), dailyRow(rs)}, c.args());
                if (batch.isEmpty()) {
                    return;
                }
                batch.forEach(b -> sink.accept((DailyRow) b[1]));
                cursor = (long) batch.getLast()[0];
            }
        };
    }

    private DailyRow dailyRow(ResultSet rs) throws SQLException {
        String counts = rs.getString("alarm_counts");
        long orgId = rs.getLong("org_id");
        Long org = rs.wasNull() ? null : orgId;
        return new DailyRow(LocalDate.parse(rs.getString("stat_date")), rs.getLong("vehicle_id"),
                rs.getString("plate_no"), org, rs.getDouble("mileage_km"), rs.getLong("drive_seconds"),
                rs.getLong("online_seconds"), rs.getDouble("max_speed"), rs.getDouble("avg_speed"),
                rs.getInt("point_count"), rs.getInt("stop_count"), rs.getLong("stop_seconds"),
                rs.getInt("alarm_count"), counts == null ? Map.of() : json.readValue(counts, COUNTS),
                DbTimes.get(rs, "first_at"), DbTimes.get(rs, "last_at"));
    }

    // ---------------- 首页趋势 ----------------

    public List<TrendPoint> trends(int days) {
        int n = Math.clamp(days, 1, 90);
        DataScope scope = scopes.current();
        LocalDate today = LocalDate.now(clock.withZone(zone));
        LocalDate from = today.minusDays(n - 1L);
        SqlConditions c = new SqlConditions().scope(scope, "org_id")
                .raw("stat_date >= ?", from.toString()).raw("stat_date <= ?", today.toString());
        Map<String, Object[]> stats = new LinkedHashMap<>();
        jdbc.query("SELECT stat_date, SUM(mileage_km), SUM(drive_seconds), SUM(CASE WHEN online_seconds > 0 THEN 1 "
                + "ELSE 0 END) FROM vh_daily_stat" + c.where() + " GROUP BY stat_date", rs -> {
            stats.put(rs.getString(1), new Object[]{rs.getDouble(2), rs.getLong(3), rs.getInt(4)});
        }, c.args());
        Instant start = from.atStartOfDay(zone).toInstant();
        int offset = zone.getRules().getOffset(clock.instant()).getTotalSeconds();
        SqlConditions a = new SqlConditions().scope(scope, "org_id").raw("started_at >= ?", DbTimes.toDb(start));
        Map<String, Long> alarms = new LinkedHashMap<>();
        jdbc.query("SELECT CAST(TIMESTAMPADD(SECOND, " + offset + ", started_at) AS DATE) AS d, COUNT(*) FROM vh_alarm"
                + a.where() + " GROUP BY d", rs -> {
            alarms.put(rs.getString(1), rs.getLong(2));
        }, a.args());
        List<TrendPoint> out = new ArrayList<>(n);
        for (LocalDate d = from; !d.isAfter(today); d = d.plusDays(1)) {
            Object[] s = stats.get(d.toString());
            out.add(new TrendPoint(d, s == null ? 0 : round((double) s[0]), s == null ? 0 : (long) s[1],
                    s == null ? 0 : (int) s[2], alarms.getOrDefault(d.toString(), 0L)));
        }
        return out;
    }

    // ---------------- 报警按车按类型 ----------------

    public record AlarmCount(Long vehicleId, String plateNo, String type, String typeName, long count) {
    }

    /** 报警按车辆 × 类型计数（实时查报警表），导出用。 */
    public List<AlarmCount> alarmCounts(ReportQuery q, DataScope scope) {
        Range r = range(q);
        SqlConditions c = new SqlConditions().scope(scope, "org_id")
                .raw("started_at >= ?", DbTimes.toDb(r.from().atStartOfDay(zone).toInstant()))
                .raw("started_at < ?", DbTimes.toDb(r.to().plusDays(1).atStartOfDay(zone).toInstant()))
                .eq("vehicle_id", q.vehicleId());
        if (q.orgId() != null) {
            c.in("org_id", hierarchy.subtree(q.orgId()));
        }
        return jdbc.query("SELECT vehicle_id, MAX(plate_no), alarm_type, MAX(type_name), COUNT(*) AS c FROM vh_alarm"
                + c.where() + " GROUP BY vehicle_id, alarm_type ORDER BY c DESC", (rs, n) -> {
            long vid = rs.getLong(1);
            return new AlarmCount(rs.wasNull() ? null : vid, rs.getString(2), rs.getString(3), rs.getString(4),
                    rs.getLong(5));
        }, c.args());
    }

    public static List<TabularExport.Column<AlarmCount>> alarmCountColumns() {
        return List.of(
                TabularExport.column("platform.col.plateNo", AlarmCount::plateNo),
                TabularExport.column("platform.col.alarmType", AlarmCount::typeName),
                TabularExport.column("platform.col.typeCode", AlarmCount::type),
                TabularExport.column("platform.col.times", AlarmCount::count));
    }

    // ---------------- 导出列 ----------------

    public static List<TabularExport.Column<VehicleSummary>> summaryColumns() {
        return List.of(
                TabularExport.column("platform.col.plateNo", VehicleSummary::plateNo),
                TabularExport.column("platform.col.mileageKm", VehicleSummary::mileageKm),
                TabularExport.column("platform.col.drivingHours", v -> hours(v.driveSeconds())),
                TabularExport.column("platform.col.onlineHours", v -> hours(v.onlineSeconds())),
                TabularExport.column("platform.col.onlineRate", v -> round(v.onlineRate() * 100)),
                TabularExport.column("platform.col.maxSpeedKmh", VehicleSummary::maxSpeed),
                TabularExport.column("platform.col.alarmCount", VehicleSummary::alarmCount),
                TabularExport.column("platform.col.stopCount", VehicleSummary::stopCount),
                TabularExport.column("platform.col.dataDays", VehicleSummary::activeDays));
    }

    public static List<TabularExport.Column<DailyRow>> dailyColumns() {
        return List.of(
                TabularExport.column("platform.col.date", r -> r.date().toString()),
                TabularExport.column("platform.col.plateNo", DailyRow::plateNo),
                TabularExport.column("platform.col.mileageKm", DailyRow::mileageKm),
                TabularExport.column("platform.col.drivingHours", r -> hours(r.driveSeconds())),
                TabularExport.column("platform.col.onlineHours", r -> hours(r.onlineSeconds())),
                TabularExport.column("platform.col.maxSpeedKmh", DailyRow::maxSpeed),
                TabularExport.column("platform.col.avgSpeedKmh", DailyRow::avgSpeed),
                TabularExport.column("platform.col.pointCount", DailyRow::pointCount),
                TabularExport.column("platform.col.stopCount", DailyRow::stopCount),
                TabularExport.column("platform.col.stopMinutes", r -> r.stopSeconds() / 60),
                TabularExport.column("platform.col.alarmCount", DailyRow::alarmCount),
                TabularExport.column("platform.col.firstFix", DailyRow::firstAt),
                TabularExport.column("platform.col.lastFix", DailyRow::lastAt));
    }

    // ---------------- 内部 ----------------

    record Range(LocalDate from, LocalDate to, long days) {
    }

    Range range(ReportQuery q) {
        LocalDate today = LocalDate.now(clock.withZone(zone));
        LocalDate to = q.to() != null ? q.to() : today;
        LocalDate from = q.from() != null ? q.from() : to.minusDays(6);
        if (from.isAfter(to)) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "platform.report.dateOrder");
        }
        long days = ChronoUnit.DAYS.between(from, to) + 1;
        if (days > props.getReport().getMaxQueryDays()) {
            throw BizException.i18n(PlatformError.REPORT_SPAN_TOO_LARGE, "platform.report.maxDays",
                    props.getReport().getMaxQueryDays());
        }
        return new Range(from, to, days);
    }

    private SqlConditions conditions(ReportQuery q, Range r, DataScope scope) {
        SqlConditions c = new SqlConditions().scope(scope, "org_id")
                .raw("stat_date >= ?", r.from().toString()).raw("stat_date <= ?", r.to().toString())
                .eq("vehicle_id", q.vehicleId());
        if (q.orgId() != null) {
            c.in("org_id", hierarchy.subtree(q.orgId()));
        }
        return c;
    }

    private int vehicleCount(Long orgId) {
        DataScope scope = scopes.current();
        var orgs = orgId == null ? null : hierarchy.subtree(orgId);
        return (int) vehicles.all().stream()
                .filter(v -> scope.allows(v.orgId()) && (orgs == null || orgs.contains(v.orgId()))).count();
    }

    private static double hours(long seconds) {
        return round(seconds / 3600.0);
    }

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }

    private static double round4(double v) {
        return Math.round(v * 10000) / 10000.0;
    }
}

package io.github.xiaowuiot.vehicle.platform.track;

import io.github.xiaowuiot.vehicle.platform.common.DbTimes;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * 轨迹按月分表：{@code vh_track_yyyyMM}（按定位时间的 UTC 月份）。
 * <p>
 * 为什么分表：1 万辆车 10 秒一个点，一个月 26 亿条。写入只碰当月的表，查询按时间定位到一两张表，
 * 过期数据直接删整张表，不用 delete 几亿行。主键 (vehicle_id, gps_time) 既是查询索引又能去重
 * （{@code INSERT IGNORE}，终端重发、补传重复的点不会报错也不会重复）。
 * <p>
 * 写入用多行 insert（一条语句 {@value #ROWS_PER_STATEMENT} 行），比逐行批处理少很多网络往返。
 * 表结构只用 H2（MySQL 模式）和 MySQL 都支持的语法。
 */
@Slf4j
public class JdbcTrackStore implements TrackStore {

    static final String PREFIX = "vh_track_";
    static final int ROWS_PER_STATEMENT = 200;
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyyMM");
    private static final String COLUMNS = "vehicle_id, gps_time, terminal_id, received_at, lng, lat, altitude, speed, "
            + "direction, mileage, alarm_flags, status_flags, replay";
    private static final int COLUMN_COUNT = 13;
    private static final String ROW_PLACEHOLDER = "(" + "?, ".repeat(COLUMN_COUNT - 1) + "?)";

    private final JdbcTemplate jdbc;
    private final Set<String> knownTables = ConcurrentHashMap.newKeySet();
    private volatile Boolean mysql;

    public JdbcTrackStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public static String tableOf(Instant gpsTime) {
        return tableOf(YearMonth.from(gpsTime.atOffset(ZoneOffset.UTC)));
    }

    public static String tableOf(YearMonth month) {
        return PREFIX + month.format(MONTH);
    }

    @Override
    public void append(List<TrackPoint> points) {
        if (points.isEmpty()) {
            return;
        }
        // 补传的点可能属于上个月，按月分组分别写
        Map<String, List<TrackPoint>> byTable = points.stream()
                .collect(Collectors.groupingBy(p -> tableOf(p.gpsTime()), TreeMap::new, Collectors.toList()));
        byTable.forEach((table, list) -> {
            ensureTable(table);
            for (int from = 0; from < list.size(); from += ROWS_PER_STATEMENT) {
                insert(table, list.subList(from, Math.min(list.size(), from + ROWS_PER_STATEMENT)));
            }
        });
    }

    private void insert(String table, List<TrackPoint> rows) {
        String sql = "INSERT IGNORE INTO " + table + " (" + COLUMNS + ") VALUES "
                + String.join(", ", Collections.nCopies(rows.size(), ROW_PLACEHOLDER));
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql);
            int i = 1;
            for (TrackPoint p : rows) {
                ps.setLong(i++, p.vehicleId());
                ps.setObject(i++, DbTimes.toDb(p.gpsTime()));
                ps.setString(i++, p.terminalId());
                ps.setObject(i++, DbTimes.toDb(p.receivedAt()));
                ps.setDouble(i++, p.lng());
                ps.setDouble(i++, p.lat());
                ps.setInt(i++, p.altitude());
                ps.setDouble(i++, p.speed());
                ps.setInt(i++, p.direction());
                if (p.mileage() == null) {
                    ps.setNull(i++, Types.DOUBLE);
                } else {
                    ps.setDouble(i++, p.mileage());
                }
                ps.setLong(i++, p.alarmFlags());
                ps.setLong(i++, p.statusFlags());
                ps.setBoolean(i++, p.replay());
            }
            return ps;
        });
    }

    @Override
    public List<TrackPoint> query(long vehicleId, Instant from, Instant to, int limit) {
        List<TrackPoint> out = new ArrayList<>();
        YearMonth last = YearMonth.from(to.atOffset(ZoneOffset.UTC));
        for (YearMonth m = YearMonth.from(from.atOffset(ZoneOffset.UTC)); !m.isAfter(last) && out.size() < limit;
             m = m.plusMonths(1)) {
            String table = tableOf(m);
            if (!exists(table)) {
                continue;
            }
            out.addAll(jdbc.query("SELECT " + COLUMNS + " FROM " + table
                            + " WHERE vehicle_id = ? AND gps_time >= ? AND gps_time <= ? ORDER BY gps_time LIMIT ?",
                    MAPPER, vehicleId, DbTimes.toDb(from), DbTimes.toDb(to), limit - out.size()));
        }
        return out;
    }

    @Override
    public int purgeBefore(YearMonth keepFrom) {
        int dropped = 0;
        for (String table : listTables()) {
            String suffix = table.substring(PREFIX.length());
            if (suffix.length() != 6 || !suffix.chars().allMatch(Character::isDigit)) {
                continue;
            }
            if (YearMonth.parse(suffix, MONTH).isBefore(keepFrom)) {
                jdbc.execute("DROP TABLE " + table);
                knownTables.remove(table);
                dropped++;
                log.info("轨迹表 {} 超过保留期，已删除", table);
            }
        }
        return dropped;
    }

    void ensureTable(String table) {
        if (knownTables.contains(table)) {
            return;
        }
        jdbc.execute("CREATE TABLE IF NOT EXISTS " + table + " ("
                + "vehicle_id BIGINT NOT NULL, "
                + "gps_time TIMESTAMP(3) NOT NULL, "
                + "terminal_id VARCHAR(32) NOT NULL, "
                + "received_at TIMESTAMP(3) NOT NULL, "
                + "lng DOUBLE NOT NULL, "
                + "lat DOUBLE NOT NULL, "
                + "altitude INT, "
                + "speed DOUBLE, "
                + "direction SMALLINT, "
                + "mileage DOUBLE, "
                + "alarm_flags BIGINT, "
                + "status_flags BIGINT, "
                + "replay BOOLEAN NOT NULL DEFAULT FALSE, "
                + "PRIMARY KEY (vehicle_id, gps_time))");
        knownTables.add(table);
    }

    private boolean exists(String table) {
        if (knownTables.contains(table)) {
            return true;
        }
        if (listTables().contains(table)) {
            knownTables.add(table);
            return true;
        }
        return false;
    }

    private List<String> listTables() {
        String sql = "SELECT table_name FROM information_schema.tables WHERE LOWER(table_name) LIKE '" + PREFIX + "%'"
                + (isMysql() ? " AND table_schema = DATABASE()" : "");
        return jdbc.queryForList(sql, String.class).stream().map(t -> t.toLowerCase(Locale.ROOT)).toList();
    }

    private boolean isMysql() {
        Boolean m = mysql;
        if (m == null) {
            String product = jdbc.execute((Connection c) -> c.getMetaData().getDatabaseProductName());
            m = product != null && product.toLowerCase(Locale.ROOT).contains("mysql");
            mysql = m;
        }
        return m;
    }

    private static final RowMapper<TrackPoint> MAPPER = (rs, n) -> {
        double mileage = rs.getDouble("mileage");
        Double mileageValue = rs.wasNull() ? null : mileage;
        return new TrackPoint(rs.getLong("vehicle_id"), rs.getString("terminal_id"), time(rs, "gps_time"),
                time(rs, "received_at"), rs.getDouble("lng"), rs.getDouble("lat"), rs.getInt("altitude"),
                rs.getDouble("speed"), rs.getInt("direction"), mileageValue, rs.getLong("alarm_flags"),
                rs.getLong("status_flags"), rs.getBoolean("replay"));
    };

    private static Instant time(ResultSet rs, String column) throws SQLException {
        return DbTimes.get(rs, column);
    }
}

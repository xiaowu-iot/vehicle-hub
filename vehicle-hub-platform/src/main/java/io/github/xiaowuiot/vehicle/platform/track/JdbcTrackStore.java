package io.github.xiaowuiot.vehicle.platform.track;

import io.github.xiaowuiot.vehicle.platform.common.DbTimes;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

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
import java.util.LinkedHashMap;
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
 * <p>
 * 位置附加信息（油量、记录仪速度、信号、卫星数，其余附加信息存 JSON）和轨迹点存在同一行。这几列是后加的：
 * 新建的月表直接带上；以前建的月表在下次写入时补列（都是可空列），只读不写的老表不改，查询时这几列按空处理。
 */
@Slf4j
public class JdbcTrackStore implements TrackStore {

    static final String PREFIX = "vh_track_";
    static final int ROWS_PER_STATEMENT = 200;
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyyMM");
    private static final String COLUMNS = "vehicle_id, gps_time, terminal_id, received_at, lng, lat, altitude, speed, "
            + "direction, mileage, alarm_flags, status_flags, replay";
    private static final int COLUMN_COUNT = 13;
    private static final String EXT_COLUMNS = "fuel, recorder_speed, signal_strength, satellites, extras";
    private static final int EXT_COLUMN_COUNT = 5;
    /** 附加信息列：列名 → 类型（老表补列用） */
    private static final String[][] EXT_DEFS = {{"fuel", "DOUBLE"}, {"recorder_speed", "DOUBLE"},
            {"signal_strength", "INT"}, {"satellites", "INT"}, {"extras", "TEXT"}};
    /** 其余附加信息 JSON 的长度上限，超过的这一点不存（防止个别终端的超长透传把表撑大） */
    static final int MAX_EXTRAS_JSON = 8 * 1024;
    private static final String ROW_PLACEHOLDER = "(" + "?, ".repeat(COLUMN_COUNT + EXT_COLUMN_COUNT - 1) + "?)";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<LinkedHashMap<String, Object>> MAP = new TypeReference<>() {
    };

    private final JdbcTemplate jdbc;
    private final Set<String> knownTables = ConcurrentHashMap.newKeySet();
    /** 已经有附加信息列的表 */
    private final Set<String> extTables = ConcurrentHashMap.newKeySet();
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
            ensureExtColumns(table);
            for (int from = 0; from < list.size(); from += ROWS_PER_STATEMENT) {
                insert(table, list.subList(from, Math.min(list.size(), from + ROWS_PER_STATEMENT)));
            }
        });
    }

    private void insert(String table, List<TrackPoint> rows) {
        String sql = "INSERT IGNORE INTO " + table + " (" + COLUMNS + ", " + EXT_COLUMNS + ") VALUES "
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
                setDouble(ps, i++, p.mileage());
                ps.setLong(i++, p.alarmFlags());
                ps.setLong(i++, p.statusFlags());
                ps.setBoolean(i++, p.replay());
                PointExtras x = p.extras();
                setDouble(ps, i++, x.fuel());
                setDouble(ps, i++, x.recorderSpeed());
                setInt(ps, i++, x.signal());
                setInt(ps, i++, x.satellites());
                String json = extrasJson(x);
                if (json == null) {
                    ps.setNull(i++, Types.VARCHAR);
                } else {
                    ps.setString(i++, json);
                }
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
            String ext = hasExtColumns(table) ? EXT_COLUMNS
                    : "NULL AS fuel, NULL AS recorder_speed, NULL AS signal_strength, NULL AS satellites, NULL AS extras";
            out.addAll(jdbc.query("SELECT " + COLUMNS + ", " + ext + " FROM " + table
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
                extTables.remove(table);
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
                + "fuel DOUBLE, "
                + "recorder_speed DOUBLE, "
                + "signal_strength INT, "
                + "satellites INT, "
                + "extras TEXT, "
                + "PRIMARY KEY (vehicle_id, gps_time))");
        knownTables.add(table);
    }

    /** 以前建的月表补上附加信息列（写入前调用） */
    void ensureExtColumns(String table) {
        if (extTables.contains(table)) {
            return;
        }
        Set<String> have = columnsOf(table);
        for (String[] def : EXT_DEFS) {
            if (!have.contains(def[0])) {
                jdbc.execute("ALTER TABLE " + table + " ADD COLUMN " + def[0] + " " + def[1]);
                log.info("轨迹表 {} 补上附加信息列 {}", table, def[0]);
            }
        }
        extTables.add(table);
    }

    private boolean hasExtColumns(String table) {
        if (extTables.contains(table)) {
            return true;
        }
        if (columnsOf(table).contains("extras")) {
            extTables.add(table);
            return true;
        }
        return false;
    }

    private Set<String> columnsOf(String table) {
        String sql = "SELECT column_name FROM information_schema.columns WHERE LOWER(table_name) = ?"
                + (isMysql() ? " AND table_schema = DATABASE()" : "");
        return jdbc.queryForList(sql, String.class, table).stream().map(c -> c.toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());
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
        PointExtras extras = new PointExtras(getDouble(rs, "fuel"), getDouble(rs, "recorder_speed"),
                getInt(rs, "signal_strength"), getInt(rs, "satellites"), readExtras(rs.getString("extras")));
        return new TrackPoint(rs.getLong("vehicle_id"), rs.getString("terminal_id"), time(rs, "gps_time"),
                time(rs, "received_at"), rs.getDouble("lng"), rs.getDouble("lat"), rs.getInt("altitude"),
                rs.getDouble("speed"), rs.getInt("direction"), getDouble(rs, "mileage"), rs.getLong("alarm_flags"),
                rs.getLong("status_flags"), rs.getBoolean("replay"), extras.empty() ? PointExtras.NONE : extras);
    };

    /** 其余附加信息转 JSON：没有为空；超过上限、转不了也按空处理（轨迹本身照常写入） */
    static String extrasJson(PointExtras x) {
        if (x.values().isEmpty()) {
            return null;
        }
        try {
            String json = JSON.writeValueAsString(x.values());
            if (json.length() > MAX_EXTRAS_JSON) {
                log.debug("附加信息 JSON 超过 {} 字符，不存", MAX_EXTRAS_JSON);
                return null;
            }
            return json;
        } catch (JacksonException e) {
            log.debug("附加信息转 JSON 失败：{}", e.toString());
            return null;
        }
    }

    static Map<String, Object> readExtras(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return JSON.readValue(json, MAP);
        } catch (JacksonException e) {
            return Map.of();
        }
    }

    private static void setDouble(PreparedStatement ps, int i, Double v) throws SQLException {
        if (v == null) {
            ps.setNull(i, Types.DOUBLE);
        } else {
            ps.setDouble(i, v);
        }
    }

    private static void setInt(PreparedStatement ps, int i, Integer v) throws SQLException {
        if (v == null) {
            ps.setNull(i, Types.INTEGER);
        } else {
            ps.setInt(i, v);
        }
    }

    private static Double getDouble(ResultSet rs, String column) throws SQLException {
        double v = rs.getDouble(column);
        return rs.wasNull() ? null : v;
    }

    private static Integer getInt(ResultSet rs, String column) throws SQLException {
        int v = rs.getInt(column);
        return rs.wasNull() ? null : v;
    }

    private static Instant time(ResultSet rs, String column) throws SQLException {
        return DbTimes.get(rs, column);
    }
}

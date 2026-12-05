package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.model.AlarmInfo;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.platform.alarm.AlarmCatalog.AlarmType;
import io.github.xiaowuiot.vehicle.platform.common.AsyncBatchWriter;
import io.github.xiaowuiot.vehicle.platform.common.DbTimes;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 报警落库：引擎线程只把快照放进有界队列，后台虚拟线程按批写（一批一个事务：先插入、再更新），
 * 每秒上千条位置里冒出来的报警也不会拖慢判断。同一条报警一批里多次更新只写最后一次。
 * <p>
 * 只写引擎负责的列；处置相关的 handle_* 列由处置接口改，两边互不覆盖。
 */
@Slf4j
public class AlarmStore implements AutoCloseable {

    private static final int MAX_DETAIL = 512;
    private static final String INSERT = """
            INSERT INTO vh_alarm (id, terminal_id, vehicle_id, org_id, plate_no, source, alarm_type, type_name,
                alarm_level, state_key, rule_id, fence_id, alarm_key, started_at, ended_at, duration_seconds,
                start_lng, start_lat, start_speed, last_lng, last_lat, last_speed, last_at, max_speed, hits, detail,
                handle_status, created_at, updated_at, version)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'UNHANDLED', ?, ?, 0)""";
    private static final String UPDATE = """
            UPDATE vh_alarm SET alarm_level = ?, ended_at = ?, duration_seconds = ?, last_lng = ?, last_lat = ?,
                last_speed = ?, last_at = ?, max_speed = ?, hits = ?, detail = ?, updated_at = ?
            WHERE id = ?""";
    private static final String SELECT_OPEN = """
            SELECT id, terminal_id, vehicle_id, org_id, plate_no, source, alarm_type, type_name, alarm_level, state_key,
                rule_id, fence_id, alarm_key, started_at, start_lng, start_lat, start_speed, last_lng, last_lat,
                last_speed, last_at, max_speed, hits, detail
            FROM vh_alarm WHERE ended_at IS NULL""";

    /** 一次写入的快照（不可变，跨线程安全）。 */
    record Row(boolean insert, long id, String terminalId, Long vehicleId, Long orgId, String plateNo,
               AlarmInfo.Source source, String type, String typeName, int level, String stateKey, Long ruleId,
               Long fenceId, String alarmKey, Instant startedAt, Instant endedAt, long durationSeconds,
               Double startLng, Double startLat, Double startSpeed, Double lastLng, Double lastLat, Double lastSpeed,
               Instant lastAt, double maxSpeed, int hits, String detail) {

        static Row of(OpenAlarm a, boolean insert) {
            DeviceRef d = a.getDevice();
            Position s = a.getStartPosition();
            Position l = a.closed() ? a.getEndPosition() : a.getLastPosition();
            String detail = a.getDetail();
            return new Row(insert, a.getId(), d.terminalId(), d.vehicleId(), d.orgId(), d.plateNo(),
                    a.getType().source(), a.getType().code(), a.getType().name(), a.getLevel(), a.getKey(),
                    a.getRuleId(), a.getFenceId(), a.getAlarmKey(), a.getStartedAt(), a.getEndedAt(),
                    a.durationSeconds(), s == null ? null : s.lng(), s == null ? null : s.lat(),
                    s == null ? null : s.speed(), l == null ? null : l.lng(), l == null ? null : l.lat(),
                    l == null ? null : l.speed(), a.closed() ? a.getEndedAt() : a.getLastAt(), a.getMaxSpeed(),
                    a.getHits(), detail == null || detail.length() <= MAX_DETAIL ? detail : detail.substring(0, MAX_DETAIL));
        }
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final AsyncBatchWriter<Row> writer;

    public AlarmStore(JdbcTemplate jdbc, TransactionTemplate tx, int capacity, int batchSize, Duration linger) {
        this.jdbc = jdbc;
        this.tx = tx;
        // 写库逻辑是静态方法，只捕获 jdbc 和 tx，构造期间不把未初始化完的 this 交给后台线程
        this.writer = new AsyncBatchWriter<>("alarm", capacity, batchSize, linger, batch -> write(jdbc, tx, batch));
    }

    public void inserted(OpenAlarm a) {
        writer.offer(Row.of(a, true));
    }

    public void updated(OpenAlarm a) {
        writer.offer(Row.of(a, false));
    }

    public int pending() {
        return writer.pending();
    }

    public long dropped() {
        return writer.dropped();
    }

    void write(List<Row> batch) {
        write(jdbc, tx, batch);
    }

    private static void write(JdbcTemplate jdbc, TransactionTemplate tx, List<Row> batch) {
        List<Row> inserts = new ArrayList<>();
        Map<Long, Row> updates = new LinkedHashMap<>();
        for (Row r : batch) {
            if (r.insert()) {
                inserts.add(r);
            } else {
                updates.put(r.id(), r);
            }
        }
        Instant now = Instant.now();
        tx.executeWithoutResult(status -> {
            if (!inserts.isEmpty()) {
                jdbc.batchUpdate(INSERT, setter(inserts, (ps, r) -> bindInsert(ps, r, now)));
            }
            if (!updates.isEmpty()) {
                List<Row> rows = List.copyOf(updates.values());
                jdbc.batchUpdate(UPDATE, setter(rows, (ps, r) -> bindUpdate(ps, r, now)));
            }
        });
    }

    /** 未结束的报警，重启后装回引擎。 */
    public List<OpenAlarm> loadOpen() {
        return jdbc.query(SELECT_OPEN, (rs, n) -> openAlarm(rs));
    }

    private static OpenAlarm openAlarm(ResultSet rs) throws SQLException {
        String code = rs.getString("alarm_type");
        AlarmInfo.Source source = AlarmInfo.Source.valueOf(rs.getString("source"));
        int level = rs.getInt("alarm_level");
        AlarmType type = AlarmCatalog.find(code).orElseGet(() -> {
            try {
                return new AlarmType(code, rs.getString("type_name"), source, level);
            } catch (SQLException e) {
                return new AlarmType(code, code, source, level);
            }
        });
        DeviceRef device = new DeviceRef(rs.getString("terminal_id"), null, longOrNull(rs, "vehicle_id"),
                rs.getString("plate_no"), null, null, longOrNull(rs, "org_id"));
        Instant started = DbTimes.get(rs, "started_at");
        Position start = position(rs, "start_lng", "start_lat", "start_speed", started);
        Instant lastAt = DbTimes.get(rs, "last_at");
        Position last = position(rs, "last_lng", "last_lat", "last_speed", lastAt);
        double maxSpeed = rs.getDouble("max_speed");
        return new OpenAlarm(rs.getLong("id"), rs.getString("state_key"), type, level, device, started, start,
                rs.getString("detail"), longOrNull(rs, "rule_id"), longOrNull(rs, "fence_id"),
                rs.getString("alarm_key"), last != null ? last : start, lastAt, maxSpeed, rs.getInt("hits"));
    }

    private static Position position(ResultSet rs, String lng, String lat, String speed, Instant at)
            throws SQLException {
        Double x = doubleOrNull(rs, lng);
        Double y = doubleOrNull(rs, lat);
        if (x == null || y == null) {
            return null;
        }
        Double v = doubleOrNull(rs, speed);
        return Position.builder().lng(x).lat(y).speed(v == null ? 0 : v).gpsTime(at).statusFlags(0b10).build();
    }

    @FunctionalInterface
    private interface RowBinder<T> {
        void setValues(PreparedStatement ps, T row) throws SQLException;
    }

    /** 一批只发一次 executeBatch（JdbcTemplate 按批量大小切分的重载在 Spring 7 已过时）。 */
    private static <T> BatchPreparedStatementSetter setter(List<T> rows, RowBinder<T> binder) {
        return new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                binder.setValues(ps, rows.get(i));
            }

            @Override
            public int getBatchSize() {
                return rows.size();
            }
        };
    }

    private static void bindInsert(PreparedStatement ps, Row r, Instant now) throws SQLException {
        int i = 1;
        ps.setLong(i++, r.id());
        ps.setString(i++, r.terminalId());
        setLong(ps, i++, r.vehicleId());
        setLong(ps, i++, r.orgId());
        ps.setString(i++, r.plateNo());
        ps.setString(i++, r.source().name());
        ps.setString(i++, r.type());
        ps.setString(i++, r.typeName());
        ps.setInt(i++, r.level());
        ps.setString(i++, r.stateKey());
        setLong(ps, i++, r.ruleId());
        setLong(ps, i++, r.fenceId());
        ps.setString(i++, r.alarmKey());
        ps.setObject(i++, DbTimes.toDb(r.startedAt()));
        ps.setObject(i++, DbTimes.toDb(r.endedAt()));
        ps.setLong(i++, r.durationSeconds());
        setDouble(ps, i++, r.startLng());
        setDouble(ps, i++, r.startLat());
        setDouble(ps, i++, r.startSpeed());
        setDouble(ps, i++, r.lastLng());
        setDouble(ps, i++, r.lastLat());
        setDouble(ps, i++, r.lastSpeed());
        ps.setObject(i++, DbTimes.toDb(r.lastAt()));
        ps.setDouble(i++, r.maxSpeed());
        ps.setInt(i++, r.hits());
        ps.setString(i++, r.detail());
        ps.setObject(i++, DbTimes.toDb(now));
        ps.setObject(i, DbTimes.toDb(now));
    }

    private static void bindUpdate(PreparedStatement ps, Row r, Instant now) throws SQLException {
        int i = 1;
        ps.setInt(i++, r.level());
        ps.setObject(i++, DbTimes.toDb(r.endedAt()));
        ps.setLong(i++, r.durationSeconds());
        setDouble(ps, i++, r.lastLng());
        setDouble(ps, i++, r.lastLat());
        setDouble(ps, i++, r.lastSpeed());
        ps.setObject(i++, DbTimes.toDb(r.lastAt()));
        ps.setDouble(i++, r.maxSpeed());
        ps.setInt(i++, r.hits());
        ps.setString(i++, r.detail());
        ps.setObject(i++, DbTimes.toDb(now));
        ps.setLong(i, r.id());
    }

    private static void setLong(PreparedStatement ps, int i, Long v) throws SQLException {
        if (v == null) {
            ps.setNull(i, Types.BIGINT);
        } else {
            ps.setLong(i, v);
        }
    }

    private static void setDouble(PreparedStatement ps, int i, Double v) throws SQLException {
        if (v == null) {
            ps.setNull(i, Types.DOUBLE);
        } else {
            ps.setDouble(i, v);
        }
    }

    private static Long longOrNull(ResultSet rs, String column) throws SQLException {
        long v = rs.getLong(column);
        return rs.wasNull() ? null : v;
    }

    private static Double doubleOrNull(ResultSet rs, String column) throws SQLException {
        double v = rs.getDouble(column);
        return rs.wasNull() ? null : v;
    }

    /** 停止接收，把队列里剩下的写完。 */
    @Override
    public void close() {
        writer.close();
    }
}

package io.github.xiaowuiot.vehicle.platform.shadow;

import io.github.xiaowuiot.vehicle.core.common.Ids;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.device.Protocol;
import io.github.xiaowuiot.vehicle.core.model.DriverIdentity;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.core.model.SafetyAlarm;
import io.github.xiaowuiot.vehicle.platform.common.DbTimes;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 设备影子落库（{@code vh_device_state}）。高频覆盖写，不走 JPA：
 * 已知存在的行批量 UPDATE，新终端批量 INSERT；不依赖各数据库不同的 upsert 语法。
 */
@Slf4j
public class DeviceStateStore {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };
    private static final String COLUMNS = "device_id, vehicle_id, org_id, online, online_changed_at, protocol, "
            + "remote_address, lng, lat, altitude, speed, direction, gps_time, located_at, acc_on, alarm_flags, "
            + "status_flags, mileage, safety_alarm, energy, sensors, driver, active_at, updated_at";
    private static final int VALUE_COUNT = 24;

    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final Set<String> persisted = ConcurrentHashMap.newKeySet();

    public DeviceStateStore(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public List<DeviceShadow> loadAll() {
        List<DeviceShadow> list = jdbc.query("SELECT terminal_id, " + COLUMNS + " FROM vh_device_state",
                (rs, n) -> map(rs));
        list.forEach(s -> persisted.add(s.terminalId()));
        return list;
    }

    public void save(List<DeviceShadow> shadows) {
        List<DeviceShadow> updates = new ArrayList<>();
        List<DeviceShadow> inserts = new ArrayList<>();
        for (DeviceShadow s : shadows) {
            (persisted.contains(s.terminalId()) ? updates : inserts).add(s);
        }
        Instant now = Instant.now();
        if (!updates.isEmpty()) {
            String set = String.join(" = ?, ", COLUMNS.split(", ")) + " = ?";
            jdbc.batchUpdate("UPDATE vh_device_state SET " + set + " WHERE terminal_id = ?", new BatchPreparedStatementSetter() {
                @Override
                public void setValues(PreparedStatement ps, int i) throws SQLException {
                    DeviceShadow s = updates.get(i);
                    bind(ps, 1, s, now);
                    ps.setString(VALUE_COUNT + 1, s.terminalId());
                }

                @Override
                public int getBatchSize() {
                    return updates.size();
                }
            });
        }
        for (DeviceShadow s : inserts) {
            try {
                jdbc.update(con -> {
                    PreparedStatement ps = con.prepareStatement("INSERT INTO vh_device_state (id, terminal_id, created_at, version, "
                            + COLUMNS + ") VALUES (?, ?, ?, 0, " + "?, ".repeat(VALUE_COUNT - 1) + "?)");
                    ps.setLong(1, Ids.next());
                    ps.setString(2, s.terminalId());
                    ps.setObject(3, DbTimes.toDb(now));
                    bind(ps, 4, s, now);
                    return ps;
                });
            } catch (DuplicateKeyException e) {
                // 别的节点先插入了：改成更新，下一轮按已存在处理
                persisted.add(s.terminalId());
                save(List.of(s));
                continue;
            }
            persisted.add(s.terminalId());
        }
    }

    private void bind(PreparedStatement ps, int start, DeviceShadow s, Instant now) throws SQLException {
        int i = start;
        DeviceRef d = s.device();
        Position p = s.position();
        setLong(ps, i++, d.deviceId());
        setLong(ps, i++, d.vehicleId());
        setLong(ps, i++, d.orgId());
        ps.setBoolean(i++, s.online());
        ps.setObject(i++, DbTimes.toDb(s.onlineChangedAt()));
        ps.setString(i++, s.protocol() == null ? null : s.protocol().name());
        ps.setString(i++, s.remoteAddress());
        if (p == null) {
            for (int k = 0; k < 11; k++) {
                ps.setNull(i++, Types.NULL);
            }
        } else {
            ps.setDouble(i++, p.lng());
            ps.setDouble(i++, p.lat());
            ps.setInt(i++, p.altitude());
            ps.setDouble(i++, p.speed());
            ps.setInt(i++, p.direction());
            ps.setObject(i++, DbTimes.toDb(p.gpsTime()));
            ps.setObject(i++, DbTimes.toDb(s.locatedAt()));
            ps.setBoolean(i++, p.accOn());
            ps.setLong(i++, p.alarmFlags());
            ps.setLong(i++, p.statusFlags());
            if (p.mileage() == null) {
                ps.setNull(i++, Types.DOUBLE);
            } else {
                ps.setDouble(i++, p.mileage());
            }
        }
        ps.setString(i++, write(s.safetyAlarm()));
        ps.setString(i++, s.energy().isEmpty() ? null : write(s.energy()));
        ps.setString(i++, s.sensors().isEmpty() ? null : write(s.sensors()));
        ps.setString(i++, write(s.driver()));
        ps.setObject(i++, DbTimes.toDb(s.activeAt()));
        ps.setObject(i, DbTimes.toDb(now));
    }

    private DeviceShadow map(ResultSet rs) throws SQLException {
        DeviceRef ref = new DeviceRef(rs.getString("terminal_id"), getLong(rs, "device_id"), getLong(rs, "vehicle_id"),
                null, null, null, getLong(rs, "org_id"));
        Position position = null;
        double lng = rs.getDouble("lng");
        if (!rs.wasNull()) {
            double mileage = rs.getDouble("mileage");
            Double mileageValue = rs.wasNull() ? null : mileage;
            position = Position.builder().lng(lng).lat(rs.getDouble("lat")).altitude(rs.getInt("altitude"))
                    .speed(rs.getDouble("speed")).direction(rs.getInt("direction"))
                    .gpsTime(DbTimes.get(rs, "gps_time")).alarmFlags(rs.getLong("alarm_flags"))
                    .statusFlags(rs.getLong("status_flags")).mileage(mileageValue).build();
        }
        String protocol = rs.getString("protocol");
        return new DeviceShadow(ref, rs.getBoolean("online"), DbTimes.get(rs, "online_changed_at"),
                protocol == null ? null : Protocol.valueOf(protocol), rs.getString("remote_address"), position,
                DbTimes.get(rs, "located_at"), read(rs.getString("safety_alarm"), SafetyAlarm.class),
                readMap(rs.getString("energy")), readMap(rs.getString("sensors")),
                read(rs.getString("driver"), DriverIdentity.class), DbTimes.get(rs, "active_at"));
    }

    private String write(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return json.writeValueAsString(value);
        } catch (JacksonException e) {
            log.debug("影子字段序列化失败：{}", e.getOriginalMessage());
            return null;
        }
    }

    private <T> T read(String text, Class<T> type) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return json.readValue(text, type);
        } catch (JacksonException e) {
            return null;
        }
    }

    private Map<String, Object> readMap(String text) {
        if (text == null || text.isBlank()) {
            return Map.of();
        }
        try {
            return json.readValue(text, MAP);
        } catch (JacksonException e) {
            return Map.of();
        }
    }

    private static void setLong(PreparedStatement ps, int i, Long v) throws SQLException {
        if (v == null) {
            ps.setNull(i, Types.BIGINT);
        } else {
            ps.setLong(i, v);
        }
    }

    private static Long getLong(ResultSet rs, String column) throws SQLException {
        long v = rs.getLong(column);
        return rs.wasNull() ? null : v;
    }
}

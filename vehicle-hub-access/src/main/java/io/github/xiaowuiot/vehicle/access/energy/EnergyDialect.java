package io.github.xiaowuiot.vehicle.access.energy;

import io.github.xiaowuiot.protocol.gb32960.Gb32960;
import io.github.xiaowuiot.protocol.gb32960.GbFrame;
import io.github.xiaowuiot.protocol.gb32960.Hj1239;
import io.github.xiaowuiot.protocol.gb32960.server.Gb32960Server;
import io.github.xiaowuiot.vehicle.access.session.AccessProtocol;
import io.github.xiaowuiot.vehicle.access.support.Values;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * GB/T 32960 与 HJ 1239 的差异：两者帧格式相同（{@link GbFrame}），命令字和数据单元不同。
 * 接入服务（协议库的 {@link Gb32960Server}）、会话、应答流程完全共用，只有这里按标准区分。
 */
public enum EnergyDialect {

    GB32960(AccessProtocol.GB32960, Gb32960Server.Dialect.GB32960, "GB/T 32960 接入服务",
            Gb32960.LOGIN, Gb32960.REALTIME, Gb32960.REISSUE, Gb32960.LOGOUT, Gb32960.HEARTBEAT, Gb32960.TIME_SYNC) {
        @Override
        Map<String, Object> decodeLogin(byte[] data) {
            Gb32960.Login l = Gb32960.Login.decode(data);
            return Values.immutableMap(ordered("time", l.time, "serial", l.serial, "iccid", l.iccid));
        }

        @Override
        Realtime decodeRealtime(byte[] data) {
            Gb32960.Realtime r = Gb32960.Realtime.decode(data);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("vehicle", ordered("vehicleStatus", r.vehicleStatus, "chargeStatus", r.chargeStatus,
                    "runMode", r.runMode, "speed", r.speed, "mileage", r.mileage, "voltage", r.voltage,
                    "current", r.current, "soc", r.soc, "dcdc", r.dcdc, "gear", r.gear, "insulation", r.insulation,
                    "accelerator", r.accelerator, "brake", r.brake));
            m.put("motors", r.motors.stream().map(x -> ordered("seq", x.seq, "status", x.status,
                    "controllerTemp", x.controllerTemp, "rpm", x.rpm, "torque", x.torque, "temp", x.temp,
                    "voltage", x.voltage, "current", x.current)).toList());
            if (r.engineStatus != null) {
                m.put("engine", ordered("status", r.engineStatus, "crankRpm", r.crankRpm, "fuelRate", r.fuelRate));
            }
            m.put("position", ordered("located", r.located, "lng", r.lng, "lat", r.lat));
            m.put("extremes", ordered("maxCellVoltage", r.maxCellVoltage, "minCellVoltage", r.minCellVoltage,
                    "maxTemp", r.maxTemp, "minTemp", r.minTemp));
            m.put("alarm", ordered("level", r.alarmLevel, "flags", r.alarmFlags, "names", r.alarmNames(),
                    "batteryFaults", r.batteryFaults, "motorFaults", r.motorFaults, "engineFaults", r.engineFaults,
                    "otherFaults", r.otherFaults));
            m.put("cellVoltages", r.cellVoltages);
            m.put("probeTemps", r.probeTemps);
            Fix fix = r.located && !(r.lng == 0 && r.lat == 0) ? new Fix(r.lng, r.lat, r.speed, r.mileage) : null;
            return new Realtime(r.time, Values.immutableMap(m), fix);
        }
    },

    HJ1239(AccessProtocol.HJ1239, Gb32960Server.Dialect.HJ1239, "HJ 1239 接入服务",
            Hj1239.LOGIN, Hj1239.REALTIME, Hj1239.REISSUE, Hj1239.LOGOUT, -1, Hj1239.TIME_SYNC) {
        @Override
        Map<String, Object> decodeLogin(byte[] data) {
            Hj1239.Login l = Hj1239.Login.decode(data);
            return Values.immutableMap(ordered("time", l.time, "serial", l.serial, "iccid", l.iccid));
        }

        @Override
        Realtime decodeRealtime(byte[] data) {
            Hj1239.Realtime r = Hj1239.Realtime.decode(data);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("flow", r.flow);
            if (r.obdProtocol != null) {
                m.put("obd", ordered("protocol", r.obdProtocol, "mil", r.mil, "diagSupport", r.diagSupport,
                        "readiness", r.readiness, "vin", r.obdVin, "faultCodes", r.faultCodes));
            }
            if (r.hasStream) {
                m.put("stream", ordered("speed", r.speed, "pressure", r.pressure, "netTorque", r.netTorque,
                        "frictionTorque", r.frictionTorque, "rpm", r.rpm, "fuelFlow", r.fuelFlow, "noxUp", r.noxUp,
                        "noxDown", r.noxDown, "urea", r.urea, "airFlow", r.airFlow, "scrInTemp", r.scrInTemp,
                        "scrOutTemp", r.scrOutTemp, "dpfDiff", r.dpfDiff, "coolantTemp", r.coolantTemp,
                        "fuelLevel", r.fuelLevel, "located", r.located, "lng", r.lng, "lat", r.lat,
                        "mileage", r.mileage));
            }
            Fix fix = r.hasStream && r.located && !(r.lng == 0 && r.lat == 0)
                    ? new Fix(r.lng, r.lat, r.speed, r.mileage) : null;
            return new Realtime(r.time, Values.immutableMap(m), fix);
        }
    };

    /** 登出数据单元带流水号时的长度：时间 6 字节 + 流水号 2 字节。 */
    private static final int LOGOUT_WITH_SERIAL = 8;

    private final AccessProtocol protocol;
    private final Gb32960Server.Dialect serverDialect;
    private final String serverName;
    private final int login;
    private final int realtime;
    private final int reissue;
    private final int logout;
    private final int heartbeat;
    private final int timeSync;

    EnergyDialect(AccessProtocol protocol, Gb32960Server.Dialect serverDialect, String serverName, int login,
                  int realtime, int reissue, int logout, int heartbeat, int timeSync) {
        this.protocol = protocol;
        this.serverDialect = serverDialect;
        this.serverName = serverName;
        this.login = login;
        this.realtime = realtime;
        this.reissue = reissue;
        this.logout = logout;
        this.heartbeat = heartbeat;
        this.timeSync = timeSync;
    }

    /** 实时 / 补发数据单元 → 平铺的结构和可能的定位。 */
    abstract Realtime decodeRealtime(byte[] data);

    /** 登入的数据单元：采集时间 + 流水号 + ICCID（32960 后面还有可充电储能子系统编码，平台不用）。 */
    abstract Map<String, Object> decodeLogin(byte[] data);

    /** 命令单元的含义。 */
    Command command(int code) {
        if (code == login) {
            return Command.LOGIN;
        }
        if (code == realtime) {
            return Command.REALTIME;
        }
        if (code == reissue) {
            return Command.REISSUE;
        }
        if (code == logout) {
            return Command.LOGOUT;
        }
        if (code == heartbeat) {
            return Command.HEARTBEAT;
        }
        if (code == timeSync) {
            return Command.TIME_SYNC;
        }
        return Command.OTHER;
    }

    public AccessProtocol protocol() {
        return protocol;
    }

    public String serverName() {
        return serverName;
    }

    /** 协议库接入服务的方言（会话协议名、登入登出心跳校时的命令字）。 */
    public Gb32960Server.Dialect serverDialect() {
        return serverDialect;
    }

    /** 登出的数据单元：登出时间 + 流水号，两个标准格式相同。老终端不带流水号时不放这一项。 */
    static Map<String, Object> decodeLogout(byte[] data) {
        Gb32960.Logout l = Gb32960.Logout.decode(data);
        return Values.immutableMap(ordered("time", l.time, "serial", data.length >= LOGOUT_WITH_SERIAL ? l.serial : null));
    }

    private static Map<String, Object> ordered(Object... kv) {
        Map<String, Object> m = LinkedHashMap.newLinkedHashMap(kv.length / 2);
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    enum Command {LOGIN, REALTIME, REISSUE, LOGOUT, HEARTBEAT, TIME_SYNC, OTHER}

    /**
     * @param collectedAt 数据采集时间（北京时间，标准里没有时区）
     * @param fix         有效定位，没有为空
     */
    record Realtime(LocalDateTime collectedAt, Map<String, Object> data, Fix fix) {
    }

    record Fix(double lng, double lat, double speed, double mileage) {
    }
}

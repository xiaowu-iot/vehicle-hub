package io.github.xiaowuiot.vehicle.access.energy;

import io.github.xiaowuiot.protocol.gb32960.Gb32960;
import io.github.xiaowuiot.protocol.gb32960.GbFrame;
import io.github.xiaowuiot.protocol.gb32960.Hj1239;
import io.github.xiaowuiot.protocol.gb32960.Hj1322;
import io.github.xiaowuiot.protocol.gb32960.server.Gb32960Server;
import io.github.xiaowuiot.vehicle.access.session.AccessProtocol;
import io.github.xiaowuiot.vehicle.access.support.Values;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * GB/T 32960、HJ 1239、HJ 1322 的差异：切包方式相同（{@link GbFrame}），帧头排布（HJ 1239 / HJ 1322 是 GB 17691 帧头，没有应答标志）、
 * 命令字和数据单元不同。接入服务（协议库的 {@link Gb32960Server}）、会话流程共用，只有这里按标准区分。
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
            // GB/T 32960 整包只有一个数据采集时间
            Fix fix = r.located && validFix(r.lng, r.lat) ? new Fix(r.lng, r.lat, r.speed, r.mileage, r.time) : null;
            return new Realtime(r.time, Values.immutableMap(m), fix);
        }
    },

    /**
     * HJ 1239 重型车：GB 17691 帧头（没有应答标志，只回校时），每条信息带自己的采集时间，末尾带签名。
     * 位置和累计里程在 DPF/SCR 或 TWC 数据流里，轨迹点时间用这条数据流的采集时间。无效值（0xFF / 0xFFFF）不放进数据。
     */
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
            Hj1239.Obd o = r.obd;
            if (o != null) {
                m.put("obd", ordered("time", o.time, "protocol", o.protocol, "mil", o.mil,
                        "diagSupport", o.diagSupport, "readiness", o.readiness, "vin", o.vin, "calId", o.calId,
                        "cvn", o.cvn, "iupr", o.iupr, "faultCountInvalid", o.faultCountInvalid ? true : null,
                        "faultCodes", o.faultCodes));
            }
            Hj1239.Stream s = r.stream;
            if (s != null) {
                m.put("stream", ordered("time", s.time, "speed", s.speed, "pressure", s.pressure,
                        "netTorque", s.netTorque, "frictionTorque", s.frictionTorque, "rpm", s.rpm,
                        "fuelFlow", s.fuelFlow, "noxUp", s.noxUp, "noxDown", s.noxDown, "urea", s.urea,
                        "airFlow", s.airFlow, "scrInTemp", s.scrInTemp, "scrOutTemp", s.scrOutTemp,
                        "dpfDiff", s.dpfDiff, "coolantTemp", s.coolantTemp, "fuelLevel", s.fuelLevel));
            }
            Hj1239.Twc w = r.twc;
            if (w != null) {
                m.put("twc", ordered("time", w.time, "withNox", w.withNox, "speed", w.speed, "pressure", w.pressure,
                        "netTorque", w.netTorque, "frictionTorque", w.frictionTorque, "rpm", w.rpm,
                        "fuelFlow", w.fuelFlow, "o2Up", w.o2Up, "o2Down", w.o2Down, "noxDown", w.noxDown,
                        "airFlow", w.airFlow, "coolantTemp", w.coolantTemp, "twcTemp", w.twcTemp));
            }
            Hj1239.Hybrid h = r.hybrid;
            if (h != null) {
                m.put("hybrid", ordered("time", h.time, "motorRpm", h.motorRpm, "motorLoad", h.motorLoad,
                        "batteryVoltage", h.batteryVoltage, "batteryCurrent", h.batteryCurrent, "soc", h.soc));
            }
            Hj1239.Supplement sp = r.supplement;
            if (sp != null) {
                m.put("supplement", ordered("time", sp.time, "torqueMode", sp.torqueMode,
                        "accelerator", sp.accelerator, "totalFuel", sp.totalFuel, "ureaTankTemp", sp.ureaTankTemp,
                        "ureaDosing", sp.ureaDosing, "totalUrea", sp.totalUrea, "dpfExhaustTemp", sp.dpfExhaustTemp));
            }
            Hj1239.Location loc = r.location();
            if (loc != null) {
                m.put("position", location(loc));
            }
            m.put("signed", r.signR != null);
            putUnparsed(m, r.unparsed, r.stopType);
            Fix fix = null;
            if (loc != null && loc.located && loc.lng != null && loc.lat != null && validFix(loc.lng, loc.lat)) {
                // 位置在哪条数据流里，就用那条的车速和采集时间
                boolean fromStream = s != null && s.location == loc;
                Double speed = fromStream ? s.speed : w != null ? w.speed : null;
                LocalDateTime at = fromStream ? s.time : w != null ? w.time : null;
                fix = new Fix(loc.lng, loc.lat, speed == null ? 0 : speed, loc.mileage, at != null ? at : r.time);
            }
            return new Realtime(latest(r.time, o == null ? null : o.time, s == null ? null : s.time,
                    w == null ? null : w.time, h == null ? null : h.time, sp == null ? null : sp.time),
                    Values.immutableMap(m), fix);
        }

        @Override
        Other decodeOther(int command, byte[] data) {
            if (command == Hj1239.REMOVAL_ALARM) {
                Hj1239.RemovalAlarm a = Hj1239.RemovalAlarm.decode(data);
                return new Other(a.time, Values.immutableMap(ordered("event", "removalAlarm", "time", a.time,
                        "serial", a.serial, "position", a.location == null ? null : location(a.location))));
            }
            if (command == Hj1239.ACTIVATION) {
                Hj1239.Activation a = Hj1239.Activation.decode(data);
                return new Other(a.time, Values.immutableMap(ordered("event", "activation", "time", a.time,
                        "chipId", a.chipId, "publicKey", a.publicKey, "vin", a.vin, "signed", a.signR != null)));
            }
            return null;
        }

        private Map<String, Object> location(Hj1239.Location l) {
            return ordered("located", l.located, "lng", l.lng, "lat", l.lat, "mileage", l.mileage);
        }
    },

    /**
     * HJ 1322 非道路移动机械：GB 17691 帧头（没有应答标志，只回校时），识别码是机械环保代码 MEIN；
     * 位置在实时信息的定位信息里（没有单独的采集时间，轨迹点时间用数据发送时间），没有累计里程。
     * 无效值（0xFF / 0xFFFF）不放进数据。
     */
    HJ1322(AccessProtocol.HJ1322, Gb32960Server.Dialect.HJ1322, "HJ 1322 接入服务",
            Hj1322.LOGIN, Hj1322.REALTIME, Hj1322.REISSUE, Hj1322.LOGOUT, -1, Hj1322.TIME_SYNC) {
        @Override
        Map<String, Object> decodeLogin(byte[] data) {
            Hj1322.Login l = Hj1322.Login.decode(data);
            return Values.immutableMap(ordered("time", l.time, "serial", l.serial, "iccid", l.iccid));
        }

        @Override
        Realtime decodeRealtime(byte[] data) {
            Hj1322.Realtime r = Hj1322.Realtime.decode(data);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("flow", r.flow);
            if (r.position != null) {
                m.put("position", position(r.position));
            }
            if (r.diag != null) {
                m.put("diag", ordered("time", r.diag.time, "protocol", r.diag.protocol, "lamp", r.diag.lamp,
                        "faultCountInvalid", r.diag.faultCountInvalid ? true : null, "faultCodes", r.diag.faultCodes));
            }
            Hj1322.Stream s = r.stream;
            if (s != null) {
                m.put("stream", ordered("time", s.time, "speed", s.speed, "pressure", s.pressure,
                        "netTorque", s.netTorque, "frictionTorque", s.frictionTorque, "rpm", s.rpm,
                        "fuelFlow", s.fuelFlow, "noxUp", s.noxUp, "noxDown", s.noxDown, "urea", s.urea,
                        "airFlow", s.airFlow, "scrInTemp", s.scrInTemp, "scrOutTemp", s.scrOutTemp,
                        "dpfDiff", s.dpfDiff, "coolantTemp", s.coolantTemp, "fuelLevel", s.fuelLevel,
                        "egrActual", s.egrActual, "egrTarget", s.egrTarget));
            }
            Hj1322.Twc w = r.twc;
            if (w != null) {
                m.put("twc", ordered("time", w.time, "speed", w.speed, "pressure", w.pressure,
                        "netTorque", w.netTorque, "frictionTorque", w.frictionTorque, "rpm", w.rpm,
                        "fuelFlow", w.fuelFlow, "o2Up", w.o2Up, "o2Down", w.o2Down, "noxDown", w.noxDown,
                        "airFlow", w.airFlow, "coolantTemp", w.coolantTemp, "twcTemp", w.twcTemp));
            }
            Hj1322.Stats st = r.stats;
            if (st != null) {
                m.put("stats", ordered("time", st.time, "refTorque", st.refTorque, "avgPower", st.avgPower,
                        "noxUpAvg", st.noxUpAvg, "noxDownAvg", st.noxDownAvg, "noxUpMass", st.noxUpMass,
                        "noxDownMass", st.noxDownMass, "scrInTempAvg", st.scrInTempAvg,
                        "scrOutTempAvg", st.scrOutTempAvg, "fuelFlowAvg", st.fuelFlowAvg, "period", st.period,
                        "validRatio", st.validRatio));
            }
            m.put("signed", r.signR != null);
            putUnparsed(m, r.unparsed, r.stopType);
            Hj1322.Position p = r.position;
            Fix fix = null;
            if (p != null && p.located && p.lng != null && p.lat != null && validFix(p.lng, p.lat)) {
                Double speed = s != null && s.speed != null ? s.speed : w != null ? w.speed : null;
                fix = new Fix(p.lng, p.lat, speed == null ? 0 : speed, null, r.time);
            }
            return new Realtime(latest(r.time, r.diag == null ? null : r.diag.time, s == null ? null : s.time,
                    w == null ? null : w.time, st == null ? null : st.time), Values.immutableMap(m), fix);
        }

        @Override
        Other decodeOther(int command, byte[] data) {
            if (command == Hj1322.REMOVAL_ALARM) {
                Hj1322.RemovalAlarm a = Hj1322.RemovalAlarm.decode(data);
                return new Other(a.time, Values.immutableMap(ordered("event", "removalAlarm", "time", a.time,
                        "serial", a.serial, "position", a.position == null ? null : position(a.position))));
            }
            if (command == Hj1322.ACTIVATION) {
                Hj1322.Activation a = Hj1322.Activation.decode(data);
                return new Other(a.time, Values.immutableMap(ordered("event", "activation", "time", a.time,
                        "positioningTerminal", a.positioningTerminal, "chipId", a.chipId, "publicKey", a.publicKey,
                        "mein", a.mein, "signed", a.signR != null)));
            }
            return null;
        }

        private Map<String, Object> position(Hj1322.Position p) {
            return ordered("located", p.located, "disconnected", p.disconnected, "lng", p.lng, "lat", p.lat);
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

    /** 登入、实时、登出之外要留记录的命令（HJ 1239 / HJ 1322 的拆除报警、激活信息），不需要的返回空。 */
    Other decodeOther(int command, byte[] data) {
        return null;
    }

    /** 帧头有没有应答标志（HJ 1239 / HJ 1322 的 GB 17691 帧头没有）。 */
    boolean hasResponseFlag() {
        return serverDialect.hasResponseFlag();
    }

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

    /** 经纬度在范围内，且不是 0,0（终端没定位时常发 0） */
    static boolean validFix(double lng, double lat) {
        return Math.abs(lng) <= 180 && Math.abs(lat) <= 90 && !(lng == 0 && lat == 0);
    }

    /** 实时信息的采集时间：各信息体采集时间里最新的，都没有时用发送时间 */
    static LocalDateTime latest(LocalDateTime sendTime, LocalDateTime... itemTimes) {
        LocalDateTime best = null;
        for (LocalDateTime t : itemTimes) {
            if (t != null && (best == null || t.isAfter(best))) {
                best = t;
            }
        }
        return best != null ? best : sendTime;
    }

    /** 没解析完的数据（自定义信息类型及之后）：记下字节数和停在哪个信息类型，排查时用 */
    private static void putUnparsed(Map<String, Object> m, int unparsed, int stopType) {
        if (unparsed > 0) {
            m.put("unparsed", unparsed);
            if (stopType >= 0) {
                m.put("unparsedType", stopType);
            }
        }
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
     * @param collectedAt 数据采集时间（北京时间，标准里没有时区）：GB/T 32960 是整包的采集时间，
     *                    HJ 1239 / HJ 1322 是各信息体采集时间里最新的，没有信息体时是数据发送时间
     * @param fix         有效定位，没有为空
     */
    record Realtime(LocalDateTime collectedAt, Map<String, Object> data, Fix fix) {
    }

    /**
     * @param mileage 终端里程，km，没有为空（HJ 1322 不带里程）
     * @param time    这个位置的采集时间（HJ 1239 是位置所在数据流的采集时间，HJ 1322 是数据发送时间）
     */
    record Fix(double lng, double lat, double speed, Double mileage, LocalDateTime time) {
    }

    /**
     * @param collectedAt 数据里的时间，没有为空
     */
    record Other(LocalDateTime collectedAt, Map<String, Object> data) {
    }
}

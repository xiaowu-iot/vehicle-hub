package io.github.xiaowuiot.vehicle.access.jt808;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;

import io.github.xiaowuiot.protocol.adas.ActiveSafetyExtension;
import io.github.xiaowuiot.protocol.adas.AdasAlarm;
import io.github.xiaowuiot.protocol.adas.AlarmMark;
import io.github.xiaowuiot.protocol.adas.BsdAlarm;
import io.github.xiaowuiot.protocol.adas.DsmAlarm;
import io.github.xiaowuiot.protocol.adas.TpmsAlarm;
import io.github.xiaowuiot.protocol.jt808.body.AlarmExtras;
import io.github.xiaowuiot.protocol.jt808.body.AreaAlarmInfo;
import io.github.xiaowuiot.protocol.jt808.body.Location;
import io.github.xiaowuiot.vehicle.access.adas.AlarmKeys;
import io.github.xiaowuiot.vehicle.access.support.Values;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.core.model.SafetyAlarm;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 808 位置（0x0200 / 0x0201 / 0x0704 的数据项）→ 与协议无关的 {@link Position} 和 {@link SafetyAlarm}。
 * <p>
 * 时间：808 里是北京时间的 BCD，没有时区信息，按平台业务时区换算成 {@link Instant}；终端没定位时常报全 0 时间，
 * 这时用平台收到的时间代替，免得轨迹里出现 2000 年的点。
 * <p>
 * 附加信息：常用的几项（里程、油量、记录仪速度、信号、卫星数）放进 Position 的专用字段；
 * 主动安全 0x64~0x67 单独解析成报警，不进 extras；其余按 {@code "0xNN"} 原样放进 extras。
 */
public class LocationTranslator {

    private final ZoneId zone;

    public LocationTranslator(ZoneId zone) {
        this.zone = zone;
    }

    public Position toPosition(Location l, Instant fallbackTime) {
        Map<String, Object> extras = new HashMap<>();
        l.getExtras().forEach((id, value) -> {
            if (!isPromoted(id)) {
                Object v = extraValue(value);
                if (v != null) {
                    extras.put("0x%02X".formatted(id), v);
                }
            }
        });
        return Position.builder()
                .lng(l.getLongitude())
                .lat(l.getLatitude())
                .altitude(l.getAltitude())
                .speed(l.getSpeed())
                .direction(l.getDirection())
                .gpsTime(toInstant(l.getTime(), fallbackTime))
                .alarmFlags(l.getAlarm())
                .statusFlags(l.getStatus())
                .mileage(l.getMileageKm())
                .fuel(l.getFuelLiters())
                .recorderSpeed(l.getRecorderSpeed())
                .signal(l.getNetworkSignal())
                .satellites(l.getSatellites())
                .extras(extras)
                .build();
    }

    /** 0x64~0x67 里解析出来的主动安全报警，没有则为空列表。 */
    public List<SafetyAlarm> safetyAlarms(Location l, Instant fallbackTime) {
        List<SafetyAlarm> alarms = new ArrayList<>(1);
        for (Object value : l.getExtras().values()) {
            if (value instanceof io.github.xiaowuiot.protocol.adas.SafetyAlarm a && a.getMark() != null) {
                alarms.add(toSafetyAlarm(a, fallbackTime));
            }
        }
        return alarms;
    }

    public Instant toInstant(LocalDateTime time, Instant fallback) {
        return time == null ? fallback : time.atZone(zone).toInstant();
    }

    SafetyAlarm toSafetyAlarm(io.github.xiaowuiot.protocol.adas.SafetyAlarm a, Instant fallbackTime) {
        AlarmMark mark = a.getMark();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("speed", a.getSpeed());
        details.put("altitude", a.getAltitude());
        details.put("lat", a.getLat());
        details.put("lng", a.getLng());
        details.put("vehicleStatus", a.getVehicleStatus());
        SafetyAlarm.Category category = switch (a) {
            case AdasAlarm x -> {
                details.put("frontSpeed", x.getFrontSpeed());
                details.put("frontDistance", x.getFrontDistance());
                details.put("departureType", x.getDepartureType());
                details.put("roadSignType", x.getRoadSignType());
                details.put("roadSignData", x.getRoadSignData());
                yield SafetyAlarm.Category.ADAS;
            }
            case DsmAlarm x -> {
                details.put("fatigueLevel", x.getFatigueLevel());
                yield SafetyAlarm.Category.DSM;
            }
            case TpmsAlarm x -> {
                details.put("tires", x.getTires().stream().map(t -> Map.<String, Object>of("position", t.position,
                        "types", t.types, "typeNames", SafetyAlarmNames.tireTypes(t.types, Messages.defaultLocale()), "kpa", t.kpa, "celsius", t.celsius,
                        "battery", t.battery)).toList());
                yield SafetyAlarm.Category.TPMS;
            }
            case BsdAlarm x -> SafetyAlarm.Category.BSD;
            default -> throw new IllegalArgumentException("未知的主动安全报警类型：" + a.getClass().getName());
        };
        return new SafetyAlarm(category, typeCode(a), SafetyAlarmNames.typeName(a), a.getLevel(), a.getFlag(), a.getAlarmId(),
                AlarmKeys.encode(mark), mark.getAttachmentCount(), AlarmKeys.dialectCode(mark.getDialect()),
                toInstant(a.getTime(), fallbackTime), details);
    }

    /** 胎压报警的类型在每个轮胎里（按位），合起来作为这条报警的类型位。 */
    private static int typeCode(io.github.xiaowuiot.protocol.adas.SafetyAlarm a) {
        if (a instanceof TpmsAlarm t) {
            return t.getTires().stream().mapToInt(x -> x.types).reduce(0, (x, y) -> x | y);
        }
        return a.getType();
    }

    private static boolean isPromoted(int id) {
        return switch (id) {
            case Location.EXTRA_MILEAGE, Location.EXTRA_FUEL, Location.EXTRA_RECORDER_SPEED,
                 Location.EXTRA_NETWORK_SIGNAL, Location.EXTRA_SATELLITES -> true;
            case ActiveSafetyExtension.EXTRA_ADAS, ActiveSafetyExtension.EXTRA_DSM, ActiveSafetyExtension.EXTRA_TPMS,
                 ActiveSafetyExtension.EXTRA_BSD -> true;
            default -> false;
        };
    }

    /**
     * 附加信息的值：整数原样；结构化的转成 Map；解析失败（主动安全报警字段对不上）或不认识的保留十六进制。
     */
    static Object extraValue(Object value) {
        return switch (value) {
            case AlarmExtras.Overspeed o -> Map.of("positionType", o.getPositionType(), "areaId", o.getAreaId());
            case AreaAlarmInfo a -> Map.of("areaType", a.getAreaType(), "areaId", a.getAreaId(),
                    "direction", a.isEnter() ? AreaAlarmInfo.ENTER : AreaAlarmInfo.EXIT);
            case AlarmExtras.SegmentTime s -> Map.of("segmentId", s.getSegmentId(), "seconds", s.getSeconds(),
                    "result", s.getResult());
            case null -> null;
            default -> Values.immutable(value);
        };
    }
}

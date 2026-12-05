package io.github.xiaowuiot.vehicle.integration.jt809;

import io.github.xiaowuiot.protocol.jt809.body.ExgMsg;
import io.github.xiaowuiot.vehicle.core.model.Position;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * 平台位置和 809 GNSS_DATA 之间的换算。最容易出错的几处：
 * <ul>
 *   <li>时间：GNSS_DATA 里是业务时区（北京时间）的年月日时分秒，不是 UTC，也不是 BCD；</li>
 *   <li>速度、里程：809 是整数 km/h、整数 km；</li>
 *   <li>海拔：UINT16，负数（低于海平面）只能报 0；</li>
 *   <li>状态位、报警位：沿用 808 的定义，直接带过去。</li>
 * </ul>
 */
public final class GnssConverter {

    private GnssConverter() {
    }

    public static ExgMsg.GnssData toGnss(Position p, ZoneId zone, Instant fallbackTime) {
        Instant t = p.gpsTime() != null ? p.gpsTime() : fallbackTime;
        int speed = (int) Math.round(Math.max(0, p.speed()));
        int recorderSpeed = p.recorderSpeed() != null ? (int) Math.round(p.recorderSpeed()) : speed;
        long mileage = p.mileage() != null ? Math.max(0, Math.round(p.mileage())) : 0;
        return new ExgMsg.GnssData(0, LocalDateTime.ofInstant(t, zone).withNano(0), p.lng(), p.lat(), Math.min(speed, 0xFFFF),
                Math.clamp(recorderSpeed, 0, 0xFFFF), mileage, Math.floorMod(p.direction(), 360),
                Math.clamp(p.altitude(), 0, 0xFFFF), p.statusFlags() & 0xFFFFFFFFL, p.alarmFlags() & 0xFFFFFFFFL);
    }

    /** 下级报上来的定位 → 平台位置（作为上级时用）。 */
    public static Position toPosition(ExgMsg.GnssData g, ZoneId zone) {
        return Position.builder()
                .lng(g.lng).lat(g.lat).altitude(g.altitude).speed(g.speed).direction(g.direction)
                .gpsTime(g.time.atZone(zone).toInstant())
                .statusFlags(g.status).alarmFlags(g.alarm)
                .mileage(g.mileageKm > 0 ? (double) g.mileageKm : null)
                .recorderSpeed((double) g.recorderSpeed)
                .build();
    }
}

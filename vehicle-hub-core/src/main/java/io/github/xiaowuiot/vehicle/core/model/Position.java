package io.github.xiaowuiot.vehicle.core.model;

import io.github.xiaowuiot.vehicle.core.geo.GeoPoint;
import lombok.Builder;

import java.time.Instant;
import java.util.Map;

/**
 * 一个定位点（与协议无关）。坐标为终端上报的 WGS84。
 *
 * @param lng          经度
 * @param lat          纬度
 * @param altitude     海拔，米
 * @param speed        速度，km/h
 * @param direction    方向，0~359，正北为 0，顺时针
 * @param gpsTime      定位时间（终端时间，已从北京时间换算成 Instant）
 * @param alarmFlags   808 报警标志位（32 位）
 * @param statusFlags  808 状态位（32 位）
 * @param mileage      终端里程，km，没有为空
 * @param fuel         油量，L，没有为空
 * @param recorderSpeed 行驶记录仪速度，km/h，没有为空
 * @param signal       无线通信网络信号强度，没有为空
 * @param satellites   GNSS 定位卫星数，没有为空
 * @param extras       其余附加信息：键为附加信息 ID 的十六进制（如 {@code "0x25"}）或解析后的名字，值为解析结果
 */
@Builder(toBuilder = true)
public record Position(double lng, double lat, int altitude, double speed, int direction, Instant gpsTime,
                       long alarmFlags, long statusFlags, Double mileage, Double fuel, Double recorderSpeed,
                       Integer signal, Integer satellites, Map<String, Object> extras) {

    public Position {
        extras = extras == null ? Map.of() : Map.copyOf(extras);
    }

    public GeoPoint point() {
        return new GeoPoint(lng, lat);
    }

    /** 状态位 bit0：ACC 开。 */
    public boolean accOn() {
        return (statusFlags & 1L) != 0;
    }

    /** 状态位 bit1：已定位。0,0 视为未定位。 */
    public boolean located() {
        return (statusFlags & 0b10L) != 0 && !(lng == 0 && lat == 0);
    }

    public boolean alarmBit(int bit) {
        return (alarmFlags & (1L << bit)) != 0;
    }

    public boolean statusBit(int bit) {
        return (statusFlags & (1L << bit)) != 0;
    }
}

package io.github.xiaowuiot.vehicle.platform.track;

import io.github.xiaowuiot.vehicle.core.geo.GeoPoint;

import java.time.Instant;

/**
 * 一个轨迹点（WGS84）。
 *
 * @param gpsTime     定位时间
 * @param receivedAt  平台收到的时间（补传点和定位时间可能差很多）
 * @param mileage     终端里程 km，没有为空
 * @param replay      盲区补传
 * @param extras      附加信息（油量、信号、卫星数、其余附加信息），没有或没开存储时为 {@link PointExtras#NONE}
 */
public record TrackPoint(long vehicleId, String terminalId, Instant gpsTime, Instant receivedAt, double lng, double lat,
                         int altitude, double speed, int direction, Double mileage, long alarmFlags, long statusFlags,
                         boolean replay, PointExtras extras) {

    public TrackPoint {
        extras = extras == null ? PointExtras.NONE : extras;
    }

    /** 不带附加信息的轨迹点 */
    public TrackPoint(long vehicleId, String terminalId, Instant gpsTime, Instant receivedAt, double lng, double lat,
                      int altitude, double speed, int direction, Double mileage, long alarmFlags, long statusFlags,
                      boolean replay) {
        this(vehicleId, terminalId, gpsTime, receivedAt, lng, lat, altitude, speed, direction, mileage, alarmFlags,
                statusFlags, replay, PointExtras.NONE);
    }

    public GeoPoint point() {
        return new GeoPoint(lng, lat);
    }

    public boolean accOn() {
        return (statusFlags & 1L) != 0;
    }

    /** 状态位 bit1 为已定位。 */
    public boolean located() {
        return (statusFlags & 0b10L) != 0;
    }
}

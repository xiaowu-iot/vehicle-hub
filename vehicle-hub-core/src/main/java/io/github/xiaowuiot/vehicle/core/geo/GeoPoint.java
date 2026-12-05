package io.github.xiaowuiot.vehicle.core.geo;

/**
 * 经纬度（度）。不带坐标系信息，平台内部和对外推送统一用 WGS84，只在给地图显示时转换。
 */
public record GeoPoint(double lng, double lat) {

    public GeoPoint {
        if (Double.isNaN(lng) || Double.isNaN(lat) || lng < -180 || lng > 180 || lat < -90 || lat > 90) {
            throw new IllegalArgumentException(io.github.xiaowuiot.vehicle.core.i18n.Messages.get("core.geo.outOfRange", String.valueOf(lng), String.valueOf(lat)));
        }
    }

    public static GeoPoint of(double lng, double lat) {
        return new GeoPoint(lng, lat);
    }

    /** 终端常见的无效定位：0,0。 */
    public boolean isZero() {
        return lng == 0 && lat == 0;
    }
}

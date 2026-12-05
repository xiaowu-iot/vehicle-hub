package io.github.xiaowuiot.vehicle.core.geo;

/**
 * 坐标系与转换。终端上报 WGS84；高德、腾讯用 GCJ-02；百度用 BD-09；天地图用 CGCS2000（与 WGS84 差异可忽略）。
 * 中国境外不做偏移。GCJ-02 → WGS84 用迭代法反算，误差在 0.5 米以内。
 */
public enum CoordinateSystem {

    WGS84, GCJ02, BD09;

    private static final double A = 6378245.0;
    private static final double EE = 0.00669342162296594323;
    private static final double X_PI = Math.PI * 3000.0 / 180.0;

    /** 把本坐标系下的点转换到 target 坐标系。 */
    public GeoPoint convert(GeoPoint p, CoordinateSystem target) {
        if (this == target) {
            return p;
        }
        GeoPoint gcj = switch (this) {
            case WGS84 -> wgs84ToGcj02(p);
            case GCJ02 -> p;
            case BD09 -> bd09ToGcj02(p);
        };
        return switch (target) {
            case WGS84 -> gcj02ToWgs84(gcj);
            case GCJ02 -> gcj;
            case BD09 -> gcj02ToBd09(gcj);
        };
    }

    public static boolean outOfChina(GeoPoint p) {
        return p.lng() < 72.004 || p.lng() > 137.8347 || p.lat() < 0.8293 || p.lat() > 55.8271;
    }

    static GeoPoint wgs84ToGcj02(GeoPoint p) {
        if (outOfChina(p)) {
            return p;
        }
        double dLat = transformLat(p.lng() - 105.0, p.lat() - 35.0);
        double dLng = transformLng(p.lng() - 105.0, p.lat() - 35.0);
        double radLat = p.lat() / 180.0 * Math.PI;
        double magic = 1 - EE * Math.sin(radLat) * Math.sin(radLat);
        double sqrtMagic = Math.sqrt(magic);
        dLat = (dLat * 180.0) / ((A * (1 - EE)) / (magic * sqrtMagic) * Math.PI);
        dLng = (dLng * 180.0) / (A / sqrtMagic * Math.cos(radLat) * Math.PI);
        return new GeoPoint(p.lng() + dLng, p.lat() + dLat);
    }

    static GeoPoint gcj02ToWgs84(GeoPoint p) {
        if (outOfChina(p)) {
            return p;
        }
        double lng = p.lng();
        double lat = p.lat();
        for (int i = 0; i < 10; i++) {
            GeoPoint g = wgs84ToGcj02(new GeoPoint(lng, lat));
            double dx = g.lng() - p.lng();
            double dy = g.lat() - p.lat();
            lng -= dx;
            lat -= dy;
            if (Math.abs(dx) < 1e-8 && Math.abs(dy) < 1e-8) {
                break;
            }
        }
        return new GeoPoint(lng, lat);
    }

    static GeoPoint gcj02ToBd09(GeoPoint p) {
        double x = p.lng();
        double y = p.lat();
        double z = Math.sqrt(x * x + y * y) + 0.00002 * Math.sin(y * X_PI);
        double theta = Math.atan2(y, x) + 0.000003 * Math.cos(x * X_PI);
        return new GeoPoint(z * Math.cos(theta) + 0.0065, z * Math.sin(theta) + 0.006);
    }

    static GeoPoint bd09ToGcj02(GeoPoint p) {
        double x = p.lng() - 0.0065;
        double y = p.lat() - 0.006;
        double z = Math.sqrt(x * x + y * y) - 0.00002 * Math.sin(y * X_PI);
        double theta = Math.atan2(y, x) - 0.000003 * Math.cos(x * X_PI);
        return new GeoPoint(z * Math.cos(theta), z * Math.sin(theta));
    }

    private static double transformLat(double x, double y) {
        double r = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * Math.sqrt(Math.abs(x));
        r += (20.0 * Math.sin(6.0 * x * Math.PI) + 20.0 * Math.sin(2.0 * x * Math.PI)) * 2.0 / 3.0;
        r += (20.0 * Math.sin(y * Math.PI) + 40.0 * Math.sin(y / 3.0 * Math.PI)) * 2.0 / 3.0;
        r += (160.0 * Math.sin(y / 12.0 * Math.PI) + 320 * Math.sin(y * Math.PI / 30.0)) * 2.0 / 3.0;
        return r;
    }

    private static double transformLng(double x, double y) {
        double r = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * Math.sqrt(Math.abs(x));
        r += (20.0 * Math.sin(6.0 * x * Math.PI) + 20.0 * Math.sin(2.0 * x * Math.PI)) * 2.0 / 3.0;
        r += (20.0 * Math.sin(x * Math.PI) + 40.0 * Math.sin(x / 3.0 * Math.PI)) * 2.0 / 3.0;
        r += (150.0 * Math.sin(x / 12.0 * Math.PI) + 300.0 * Math.sin(x / 30.0 * Math.PI)) * 2.0 / 3.0;
        return r;
    }
}

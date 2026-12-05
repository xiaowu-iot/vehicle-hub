package io.github.xiaowuiot.vehicle.platform.fence;

import io.github.xiaowuiot.vehicle.core.geo.GeoMath;
import io.github.xiaowuiot.vehicle.core.geo.GeoPoint;

import java.util.Collection;

/**
 * 外包矩形（度）。空间索引的预筛：先比矩形，命中了再做精确的几何判断。
 */
public record BoundingBox(double minLng, double minLat, double maxLng, double maxLat) {

    /** 一度纬度多少米：和 GeoMath 的球面距离用同一个地球半径，再留千分之一余量，外包矩形宁大勿小 */
    private static final double METERS_PER_DEGREE = GeoMath.EARTH_RADIUS * Math.PI / 180 / 1.001;

    public static BoundingBox of(Collection<GeoPoint> points) {
        double minLng = Double.MAX_VALUE, minLat = Double.MAX_VALUE;
        double maxLng = -Double.MAX_VALUE, maxLat = -Double.MAX_VALUE;
        for (GeoPoint p : points) {
            minLng = Math.min(minLng, p.lng());
            minLat = Math.min(minLat, p.lat());
            maxLng = Math.max(maxLng, p.lng());
            maxLat = Math.max(maxLat, p.lat());
        }
        return new BoundingBox(minLng, minLat, maxLng, maxLat);
    }

    public boolean contains(GeoPoint p) {
        return p.lng() >= minLng && p.lng() <= maxLng && p.lat() >= minLat && p.lat() <= maxLat;
    }

    /** 向四周各扩展若干米（圆形半径、路线半宽）。经度方向按最靠近极点的纬度换算，宁大勿小。 */
    public BoundingBox expand(double meters) {
        if (meters <= 0) {
            return this;
        }
        double dLat = meters / METERS_PER_DEGREE;
        double maxAbsLat = Math.min(89.0, Math.max(Math.abs(minLat), Math.abs(maxLat)) + dLat);
        double dLng = meters / (METERS_PER_DEGREE * Math.cos(Math.toRadians(maxAbsLat)));
        return new BoundingBox(Math.max(-180, minLng - dLng), Math.max(-90, minLat - dLat),
                Math.min(180, maxLng + dLng), Math.min(90, maxLat + dLat));
    }
}

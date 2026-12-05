package io.github.xiaowuiot.vehicle.core.geo;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * 几何计算：距离、点在多边形内（围栏）、点到线段距离（偏离路线）、Douglas–Peucker 轨迹抽稀。
 */
public final class GeoMath {

    /** 地球平均半径，米 */
    public static final double EARTH_RADIUS = 6371008.8;

    private GeoMath() {
    }

    /** 两点球面距离（Haversine），米。 */
    public static double distance(GeoPoint a, GeoPoint b) {
        double dLat = Math.toRadians(b.lat() - a.lat());
        double dLng = Math.toRadians(b.lng() - a.lng());
        double h = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(a.lat())) * Math.cos(Math.toRadians(b.lat()))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * EARTH_RADIUS * Math.asin(Math.min(1, Math.sqrt(h)));
    }

    public static boolean inCircle(GeoPoint p, GeoPoint center, double radiusMeters) {
        return distance(p, center) <= radiusMeters;
    }

    /** 矩形：左上、右下两个角点。 */
    public static boolean inRectangle(GeoPoint p, GeoPoint leftTop, GeoPoint rightBottom) {
        return p.lng() >= Math.min(leftTop.lng(), rightBottom.lng()) && p.lng() <= Math.max(leftTop.lng(), rightBottom.lng())
                && p.lat() >= Math.min(leftTop.lat(), rightBottom.lat()) && p.lat() <= Math.max(leftTop.lat(), rightBottom.lat());
    }

    /** 点是否在多边形内（射线法，边界上算在内）。 */
    public static boolean inPolygon(GeoPoint p, List<GeoPoint> polygon) {
        boolean in = false;
        for (int i = 0, j = polygon.size() - 1; i < polygon.size(); j = i++) {
            GeoPoint a = polygon.get(i);
            GeoPoint b = polygon.get(j);
            if (onSegment(p, a, b)) {
                return true;
            }
            if ((a.lat() > p.lat()) != (b.lat() > p.lat())
                    && p.lng() < (b.lng() - a.lng()) * (p.lat() - a.lat()) / (b.lat() - a.lat()) + a.lng()) {
                in = !in;
            }
        }
        return in;
    }

    /** 点到线段的最短距离，米（局部平面近似，几十公里内误差可忽略）。 */
    public static double distanceToSegment(GeoPoint p, GeoPoint a, GeoPoint b) {
        double k = Math.cos(Math.toRadians(p.lat()));
        double ax = (a.lng() - p.lng()) * k;
        double ay = a.lat() - p.lat();
        double bx = (b.lng() - p.lng()) * k;
        double by = b.lat() - p.lat();
        double dx = bx - ax;
        double dy = by - ay;
        double len2 = dx * dx + dy * dy;
        double t = len2 == 0 ? 0 : Math.clamp(-(ax * dx + ay * dy) / len2, 0.0, 1.0);
        double cx = ax + t * dx;
        double cy = ay + t * dy;
        return Math.toRadians(Math.sqrt(cx * cx + cy * cy)) * EARTH_RADIUS;
    }

    /** 点到折线的最短距离，米。 */
    public static double distanceToPolyline(GeoPoint p, List<GeoPoint> line) {
        if (line.isEmpty()) {
            return Double.MAX_VALUE;
        }
        if (line.size() == 1) {
            return distance(p, line.getFirst());
        }
        double best = Double.MAX_VALUE;
        for (int i = 1; i < line.size(); i++) {
            best = Math.min(best, distanceToSegment(p, line.get(i - 1), line.get(i)));
        }
        return best;
    }

    /**
     * Douglas–Peucker 抽稀，返回保留点的下标（升序），调用方据此保留原始点的其他属性（时间、速度）。
     *
     * @param toleranceMeters 容差，米
     */
    public static int[] simplifyIndexes(List<GeoPoint> points, double toleranceMeters) {
        int n = points.size();
        if (n < 3) {
            int[] all = new int[n];
            for (int i = 0; i < n; i++) {
                all[i] = i;
            }
            return all;
        }
        boolean[] keep = new boolean[n];
        keep[0] = true;
        keep[n - 1] = true;
        // 显式栈，长轨迹不会栈溢出
        ArrayDeque<int[]> stack = new ArrayDeque<>();
        stack.push(new int[]{0, n - 1});
        while (!stack.isEmpty()) {
            int[] range = stack.pop();
            double max = 0;
            int index = -1;
            for (int i = range[0] + 1; i < range[1]; i++) {
                double d = distanceToSegment(points.get(i), points.get(range[0]), points.get(range[1]));
                if (d > max) {
                    max = d;
                    index = i;
                }
            }
            if (index > 0 && max > toleranceMeters) {
                keep[index] = true;
                stack.push(new int[]{range[0], index});
                stack.push(new int[]{index, range[1]});
            }
        }
        int count = 0;
        for (boolean k : keep) {
            if (k) {
                count++;
            }
        }
        int[] result = new int[count];
        for (int i = 0, j = 0; i < n; i++) {
            if (keep[i]) {
                result[j++] = i;
            }
        }
        return result;
    }

    public static List<GeoPoint> simplify(List<GeoPoint> points, double toleranceMeters) {
        int[] idx = simplifyIndexes(points, toleranceMeters);
        List<GeoPoint> out = new ArrayList<>(idx.length);
        for (int i : idx) {
            out.add(points.get(i));
        }
        return out;
    }

    private static boolean onSegment(GeoPoint p, GeoPoint a, GeoPoint b) {
        double cross = (p.lng() - a.lng()) * (b.lat() - a.lat()) - (p.lat() - a.lat()) * (b.lng() - a.lng());
        return Math.abs(cross) <= 1e-12
                && p.lng() >= Math.min(a.lng(), b.lng()) && p.lng() <= Math.max(a.lng(), b.lng())
                && p.lat() >= Math.min(a.lat(), b.lat()) && p.lat() <= Math.max(a.lat(), b.lat());
    }
}

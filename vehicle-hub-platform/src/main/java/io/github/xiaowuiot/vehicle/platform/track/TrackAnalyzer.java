package io.github.xiaowuiot.vehicle.platform.track;

import io.github.xiaowuiot.vehicle.core.geo.GeoMath;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 轨迹分析（纯函数）：漂移过滤、停留点识别、里程。
 */
public final class TrackAnalyzer {

    /** 连续这么多个点都落在「跳过去」的位置附近，说明车真的到了那里（断线重连、终端重启），不是漂移。 */
    static final int JUMP_CONFIRM = 3;

    private TrackAnalyzer() {
    }

    /**
     * 停留：速度低于阈值且持续时间不短于 minDuration。
     *
     * @param accOn 停留开始时 ACC 状态（熄火停车 / 怠速停车）
     */
    public record Stop(Instant start, Instant end, long seconds, double lng, double lat, boolean accOn) {
    }

    /**
     * 过滤漂移点：未定位的点、和上一个保留点之间推算速度超过 maxSpeedKmh 的点。
     */
    public static List<TrackPoint> filterDrift(List<TrackPoint> points, double maxSpeedKmh) {
        List<TrackPoint> kept = new ArrayList<>(points.size());
        List<TrackPoint> jumped = new ArrayList<>();
        for (TrackPoint p : points) {
            if (!p.located() || (p.lng() == 0 && p.lat() == 0)) {
                continue;
            }
            if (!kept.isEmpty() && isDrift(kept.getLast(), p, maxSpeedKmh)) {
                if (!jumped.isEmpty() && isDrift(jumped.getLast(), p, maxSpeedKmh)) {
                    jumped.clear();
                }
                jumped.add(p);
                if (jumped.size() >= JUMP_CONFIRM) {
                    kept.addAll(jumped);
                    jumped.clear();
                }
                continue;
            }
            jumped.clear();
            kept.add(p);
        }
        return kept;
    }

    static boolean isDrift(TrackPoint prev, TrackPoint p, double maxSpeedKmh) {
        double meters = GeoMath.distance(prev.point(), p.point());
        long seconds = Math.abs(Duration.between(prev.gpsTime(), p.gpsTime()).toSeconds());
        if (seconds == 0) {
            return meters > 100;
        }
        return meters / seconds * 3.6 > maxSpeedKmh;
    }

    /** 识别停留点。点按时间升序。 */
    public static List<Stop> stops(List<TrackPoint> points, Duration minDuration, double speedThreshold) {
        List<Stop> stops = new ArrayList<>();
        int start = -1;
        for (int i = 0; i <= points.size(); i++) {
            boolean still = i < points.size() && points.get(i).speed() < speedThreshold;
            if (still && start < 0) {
                start = i;
            } else if (!still && start >= 0) {
                TrackPoint a = points.get(start);
                // 停留结束时间取下一个开始移动的点（更接近真实离开时间），没有就取最后一个静止点
                TrackPoint b = i < points.size() ? points.get(i) : points.get(i - 1);
                Duration d = Duration.between(a.gpsTime(), b.gpsTime());
                if (d.compareTo(minDuration) >= 0) {
                    stops.add(new Stop(a.gpsTime(), b.gpsTime(), d.toSeconds(), a.lng(), a.lat(), a.accOn()));
                }
                start = -1;
            }
        }
        return stops;
    }

    /** 按相邻点球面距离累加的里程，米。 */
    public static double distanceMeters(List<TrackPoint> points) {
        double total = 0;
        for (int i = 1; i < points.size(); i++) {
            total += GeoMath.distance(points.get(i - 1).point(), points.get(i).point());
        }
        return total;
    }

    /**
     * 终端里程表推算的里程（km）：最后一个有效读数减第一个。终端上报了里程时以它为准，
     * GPS 点累加会因为采样间隔把弯道算短。读数缺失或回退（终端重置）返回 null。
     */
    public static Double meterKm(List<TrackPoint> points) {
        Double first = null;
        Double last = null;
        for (TrackPoint p : points) {
            if (p.mileage() != null && p.mileage() > 0) {
                if (first == null) {
                    first = p.mileage();
                }
                last = p.mileage();
            }
        }
        return first == null || last < first ? null : last - first;
    }
}

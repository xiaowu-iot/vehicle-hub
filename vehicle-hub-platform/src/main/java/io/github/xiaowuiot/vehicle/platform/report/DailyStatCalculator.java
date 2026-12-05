package io.github.xiaowuiot.vehicle.platform.report;

import io.github.xiaowuiot.vehicle.platform.shadow.DeviceShadow;
import io.github.xiaowuiot.vehicle.platform.track.TrackAnalyzer;
import io.github.xiaowuiot.vehicle.platform.track.TrackPoint;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 一辆车一天的统计（纯函数）：轨迹点 + 在线区间 + 报警计数 → 里程、行驶时长、在线时长、最高速度、停车次数……
 */
public final class DailyStatCalculator {

    private DailyStatCalculator() {
    }

    /**
     * @param maxGap   相邻两点超过这个间隔不计入行驶 / 在线时长（断线、盲区）
     * @param driftKmh 推算速度超过它的点视为漂移
     */
    public record Settings(Duration maxGap, double driftKmh, Duration stopMinDuration, double stopSpeed) {
    }

    public record Interval(Instant from, Instant to) {
    }

    /**
     * @param online 在线区间（来自上下线记录）；为空时用轨迹点推算（相邻两点间隔不超过 maxGap 视为在线）
     */
    public record Input(Instant dayStart, Instant dayEnd, List<TrackPoint> points, List<Interval> online,
                        Map<String, Long> alarms) {
    }

    public record Result(double mileageKm, long driveSeconds, long onlineSeconds, double maxSpeed, double avgSpeed,
                         int pointCount, int stopCount, long stopSeconds, int alarmCount, Map<String, Long> alarms,
                         Instant firstAt, Instant lastAt) {

        public boolean empty() {
            return pointCount == 0 && onlineSeconds == 0 && alarmCount == 0;
        }
    }

    public static Result compute(Input in, Settings s) {
        List<TrackPoint> kept = TrackAnalyzer.filterDrift(in.points(), s.driftKmh());
        long maxGap = s.maxGap().toSeconds();
        long drive = 0;
        long onlineByPoints = 0;
        double maxSpeed = 0;
        for (int i = 0; i < kept.size(); i++) {
            TrackPoint b = kept.get(i);
            maxSpeed = Math.max(maxSpeed, b.speed());
            if (i == 0) {
                continue;
            }
            TrackPoint a = kept.get(i - 1);
            long gap = Duration.between(a.gpsTime(), b.gpsTime()).toSeconds();
            if (gap <= 0 || gap > maxGap) {
                continue;
            }
            onlineByPoints += gap;
            if (a.speed() >= DeviceShadow.MOVING_SPEED && b.speed() >= DeviceShadow.MOVING_SPEED) {
                drive += gap;
            }
        }
        // 终端上报了里程表读数时以它为准（GPS 点累加会把弯道算短）；读数缺失或回退时用点累加
        Double meter = TrackAnalyzer.meterKm(kept);
        double mileage = meter != null ? meter : TrackAnalyzer.distanceMeters(kept) / 1000;
        long online = in.online().isEmpty() ? onlineByPoints : clippedSeconds(in.online(), in.dayStart(), in.dayEnd());
        List<TrackAnalyzer.Stop> stops = TrackAnalyzer.stops(kept, s.stopMinDuration(), s.stopSpeed());
        long stopSeconds = stops.stream().mapToLong(TrackAnalyzer.Stop::seconds).sum();
        int alarmCount = (int) in.alarms().values().stream().mapToLong(Long::longValue).sum();
        double avg = drive == 0 ? 0 : mileage / (drive / 3600.0);
        return new Result(round(mileage), drive, online, round(maxSpeed), round(avg), kept.size(), stops.size(),
                stopSeconds, alarmCount, Map.copyOf(in.alarms()), kept.isEmpty() ? null : kept.getFirst().gpsTime(),
                kept.isEmpty() ? null : kept.getLast().gpsTime());
    }

    /** 区间与 [start, end) 相交部分的总秒数（区间可能重叠：一车多终端）。 */
    static long clippedSeconds(List<Interval> intervals, Instant start, Instant end) {
        List<Interval> sorted = intervals.stream()
                .map(i -> new Interval(i.from().isBefore(start) ? start : i.from(), i.to().isAfter(end) ? end : i.to()))
                .filter(i -> i.to().isAfter(i.from()))
                .sorted((x, y) -> x.from().compareTo(y.from())).toList();
        long total = 0;
        Instant curStart = null;
        Instant curEnd = null;
        for (Interval i : sorted) {
            if (curEnd == null || i.from().isAfter(curEnd)) {
                if (curEnd != null) {
                    total += Duration.between(curStart, curEnd).toSeconds();
                }
                curStart = i.from();
                curEnd = i.to();
            } else if (i.to().isAfter(curEnd)) {
                curEnd = i.to();
            }
        }
        if (curEnd != null) {
            total += Duration.between(curStart, curEnd).toSeconds();
        }
        return total;
    }

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }
}

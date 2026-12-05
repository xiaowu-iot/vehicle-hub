package io.github.xiaowuiot.vehicle.platform.track;

import io.github.xiaowuiot.vehicle.core.geo.GeoMath;
import io.github.xiaowuiot.vehicle.core.geo.GeoPoint;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class TrackAnalyzerTest {

    private static final Instant T0 = Instant.parse("2026-12-01T00:00:00Z");
    /** ACC 开 + 已定位 */
    private static final long STATUS = 0b11;

    static TrackPoint point(int second, double lng, double lat, double speed, Double mileage) {
        return new TrackPoint(1L, "13800000001", T0.plusSeconds(second), T0.plusSeconds(second), lng, lat, 10, speed,
                90, mileage, 0, STATUS, false);
    }

    @Test
    void detectsStopsLongerThanThreshold() {
        List<TrackPoint> points = new ArrayList<>();
        // 0~60 秒行驶，60~360 秒停 5 分钟，360~420 秒行驶，420~480 秒短暂停 1 分钟，再行驶
        for (int s = 0; s < 60; s += 10) {
            points.add(point(s, 116.0 + s * 1e-4, 39.9, 40, null));
        }
        for (int s = 60; s <= 360; s += 30) {
            points.add(point(s, 116.006, 39.9, 0, null));
        }
        for (int s = 370; s < 420; s += 10) {
            points.add(point(s, 116.006 + (s - 360) * 1e-4, 39.9, 40, null));
        }
        for (int s = 420; s <= 480; s += 30) {
            points.add(point(s, 116.02, 39.9, 0.5, null));
        }
        points.add(point(490, 116.021, 39.9, 30, null));

        List<TrackAnalyzer.Stop> stops = TrackAnalyzer.stops(points, Duration.ofMinutes(3), 1.0);

        assertThat(stops).hasSize(1);
        TrackAnalyzer.Stop stop = stops.getFirst();
        assertThat(stop.start()).isEqualTo(T0.plusSeconds(60));
        assertThat(stop.end()).isEqualTo(T0.plusSeconds(370));
        assertThat(stop.seconds()).isEqualTo(310);
        assertThat(stop.accOn()).isTrue();
    }

    @Test
    void stopAtEndOfTrackIsCounted() {
        List<TrackPoint> points = List.of(point(0, 116, 39.9, 30, null), point(10, 116.001, 39.9, 0, null),
                point(400, 116.001, 39.9, 0, null));
        assertThat(TrackAnalyzer.stops(points, Duration.ofMinutes(3), 1.0)).singleElement()
                .satisfies(s -> assertThat(s.seconds()).isEqualTo(390));
    }

    @Test
    void distanceSumsSegments() {
        List<TrackPoint> points = List.of(point(0, 116.0, 39.9, 30, null), point(60, 116.01, 39.9, 30, null),
                point(120, 116.01, 39.91, 30, null));
        double expected = GeoMath.distance(GeoPoint.of(116.0, 39.9), GeoPoint.of(116.01, 39.9))
                + GeoMath.distance(GeoPoint.of(116.01, 39.9), GeoPoint.of(116.01, 39.91));
        assertThat(TrackAnalyzer.distanceMeters(points)).isCloseTo(expected, within(0.001));
        // 经度 0.01° 在北纬 39.9° 约 853 米，纬度 0.01° 约 1112 米
        assertThat(TrackAnalyzer.distanceMeters(points)).isCloseTo(1965, within(10.0));
    }

    @Test
    void meterMileageUsesFirstAndLastValidReading() {
        List<TrackPoint> points = List.of(point(0, 116, 39.9, 30, null), point(10, 116, 39.9, 30, 1000.5),
                point(20, 116, 39.9, 30, 0.0), point(30, 116, 39.9, 30, 1012.0));
        assertThat(TrackAnalyzer.meterKm(points)).isCloseTo(11.5, within(1e-9));
        // 里程表回退（终端重置）不可信
        assertThat(TrackAnalyzer.meterKm(List.of(point(0, 116, 39.9, 0, 500.0), point(10, 116, 39.9, 0, 3.0)))).isNull();
    }

    @Test
    void driftPointsAreRemovedButRealJumpsKept() {
        List<TrackPoint> points = new ArrayList<>();
        points.add(point(0, 116.000, 39.9, 30, null));
        points.add(point(10, 116.001, 39.9, 30, null));
        // 10 秒跳到 50 公里外：漂移
        points.add(point(20, 116.600, 39.9, 30, null));
        points.add(point(30, 116.002, 39.9, 30, null));
        // 断线很久后在 30 公里外连续出现 3 个点：车确实到了那里
        points.add(point(40, 116.350, 39.9, 30, null));
        points.add(point(50, 116.351, 39.9, 30, null));
        points.add(point(60, 116.352, 39.9, 30, null));
        // 未定位的点
        points.add(new TrackPoint(1L, "13800000001", T0.plusSeconds(70), T0, 116.353, 39.9, 0, 30, 0, null, 0, 0b01, false));

        List<TrackPoint> kept = TrackAnalyzer.filterDrift(points, 160);

        assertThat(kept).extracting(TrackPoint::lng).containsExactly(116.000, 116.001, 116.002, 116.350, 116.351, 116.352);
    }
}

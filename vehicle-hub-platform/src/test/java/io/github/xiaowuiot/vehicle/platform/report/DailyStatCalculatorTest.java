package io.github.xiaowuiot.vehicle.platform.report;

import io.github.xiaowuiot.vehicle.platform.track.TrackPoint;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DailyStatCalculatorTest {

    static final Instant DAY = Instant.parse("2026-11-30T16:00:00Z");
    static final DailyStatCalculator.Settings SETTINGS = new DailyStatCalculator.Settings(Duration.ofMinutes(5), 160,
            Duration.ofMinutes(3), 1.0);

    static TrackPoint point(int seconds, double lng, double speed, Double mileage) {
        return new TrackPoint(1, "t", DAY.plusSeconds(seconds), DAY.plusSeconds(seconds), lng, 30, 0, speed, 0,
                mileage, 0, 0b11, false);
    }

    @Test
    void mileageDriveStopsAndAlarms() {
        List<TrackPoint> points = new ArrayList<>();
        // 08:00 起开 1 小时（每分钟一个点，60 km/h，每分钟 1 公里），里程表从 1000 走到 1060
        int t = 8 * 3600;
        double lng = 120;
        for (int i = 0; i <= 60; i++, t += 60) {
            points.add(point(t, lng, 60, 1000.0 + i));
            lng += 0.01036;
        }
        // 停 10 分钟
        for (int i = 0; i < 10; i++, t += 60) {
            points.add(point(t, lng, 0, 1060.0));
        }
        var r = DailyStatCalculator.compute(new DailyStatCalculator.Input(DAY, DAY.plus(Duration.ofDays(1)), points,
                List.of(), Map.of("PLATFORM_OVERSPEED", 2L, "TERMINAL_EMERGENCY", 1L)), SETTINGS);

        assertThat(r.mileageKm()).isEqualTo(60.0);
        assertThat(r.driveSeconds()).isEqualTo(3600);
        assertThat(r.onlineSeconds()).isEqualTo((60 + 10) * 60L);
        assertThat(r.maxSpeed()).isEqualTo(60.0);
        assertThat(r.avgSpeed()).isEqualTo(60.0);
        assertThat(r.stopCount()).isEqualTo(1);
        assertThat(r.stopSeconds()).isEqualTo(9 * 60);
        assertThat(r.alarmCount()).isEqualTo(3);
        assertThat(r.pointCount()).isEqualTo(71);
    }

    @Test
    void gapsNotCountedAndOnlineFromIntervals() {
        List<TrackPoint> points = List.of(point(0, 120, 30, null), point(60, 120.005, 30, null),
                point(3600, 120.3, 30, null), point(3660, 120.305, 30, null));
        var online = List.of(new DailyStatCalculator.Interval(DAY.minusSeconds(3600), DAY.plusSeconds(7200)),
                new DailyStatCalculator.Interval(DAY.plusSeconds(3600), DAY.plusSeconds(10800)));
        var r = DailyStatCalculator.compute(new DailyStatCalculator.Input(DAY, DAY.plus(Duration.ofDays(1)), points,
                online, Map.of()), SETTINGS);
        // 中间断了快一小时：不计入行驶时长；在线区间重叠部分只算一次，从当天零点算起
        assertThat(r.driveSeconds()).isEqualTo(120);
        assertThat(r.onlineSeconds()).isEqualTo(10800);
        assertThat(r.mileageKm()).isGreaterThan(0);
    }

    @Test
    void emptyDay() {
        var r = DailyStatCalculator.compute(new DailyStatCalculator.Input(DAY, DAY.plus(Duration.ofDays(1)), List.of(),
                List.of(), Map.of()), SETTINGS);
        assertThat(r.empty()).isTrue();
    }
}

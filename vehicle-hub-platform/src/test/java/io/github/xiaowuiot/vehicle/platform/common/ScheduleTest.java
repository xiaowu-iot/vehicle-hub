package io.github.xiaowuiot.vehicle.platform.common;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ScheduleTest {

    static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    /** 北京时间。 */
    static Instant bj(String local) {
        return java.time.LocalDateTime.parse(local).atZone(ZONE).toInstant();
    }

    @Test
    void weekdayDaytime() {
        Schedule s = new Schedule(List.of(new Schedule.Slot(Set.of(1, 2, 3, 4, 5), "08:00", "18:00")));
        assertThat(s.active(bj("2026-12-04T09:00"), ZONE)).isTrue();   // 周五
        assertThat(s.active(bj("2026-12-04T18:00"), ZONE)).isFalse();
        assertThat(s.active(bj("2026-12-05T09:00"), ZONE)).isFalse();  // 周六
    }

    @Test
    void overnightBelongsToStartDay() {
        Schedule s = new Schedule(List.of(new Schedule.Slot(Set.of(5), "22:00", "06:00")));
        assertThat(s.active(bj("2026-12-04T23:00"), ZONE)).isTrue();   // 周五夜里
        assertThat(s.active(bj("2026-12-05T05:59"), ZONE)).isTrue();   // 延续到周六凌晨
        assertThat(s.active(bj("2026-12-05T23:00"), ZONE)).isFalse();  // 周六夜里不算
    }

    @Test
    void emptyMeansAlways() {
        assertThat(Schedule.ALWAYS.active(Instant.now(), ZONE)).isTrue();
        assertThat(new Schedule(List.of(new Schedule.Slot(null, null, "24:00"))).active(bj("2026-12-04T23:59"), ZONE))
                .isTrue();
    }
}

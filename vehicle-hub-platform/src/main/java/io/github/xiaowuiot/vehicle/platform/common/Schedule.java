package io.github.xiaowuiot.vehicle.platform.common;

import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Set;

/**
 * 生效时间段：若干个「星期 + 时段」，按业务时区判断。没有时段表示全天候生效。
 * <p>
 * 时段可以跨午夜（22:00~06:00），跨过去的那部分算前一天的：周五 22:00~06:00 覆盖周六凌晨。
 * 结束时间可以写 24:00。存库时整体序列化成 JSON。
 */
@Schema(description = "生效时间段，slots 为空表示全天候")
public record Schedule(List<Slot> slots) {

    public static final Schedule ALWAYS = new Schedule(List.of());

    public Schedule {
        slots = slots == null ? List.of() : List.copyOf(slots);
    }

    /**
     * @param days 星期几，1 周一 … 7 周日；空表示每天
     * @param from 开始时间 HH:mm，空表示 00:00
     * @param to   结束时间 HH:mm（不含），空或 24:00 表示到当天结束
     */
    public record Slot(@Schema(description = "星期几：1 周一 … 7 周日，空表示每天") Set<Integer> days,
                       @Schema(description = "开始 HH:mm", example = "08:00") String from,
                       @Schema(description = "结束 HH:mm（不含），可写 24:00", example = "18:00") String to) {

        public Slot {
            days = days == null ? Set.of() : Set.copyOf(days);
            if (days.stream().anyMatch(d -> d == null || d < 1 || d > 7)) {
                throw BizException.i18n(CommonError.BAD_REQUEST, "platform.schedule.weekday");
            }
            minuteOf(from, 0);
            minuteOf(to, 24 * 60);
        }

        boolean covers(LocalDateTime t) {
            int start = minuteOf(from, 0);
            int end = minuteOf(to, 24 * 60);
            int now = t.getHour() * 60 + t.getMinute();
            DayOfWeek day = t.getDayOfWeek();
            if (start < end) {
                return matches(day) && now >= start && now < end;
            }
            // 跨午夜：当天的后半段，或者前一天开始的那段延续到今天
            return matches(day) && now >= start || matches(day.minus(1)) && now < end;
        }

        private boolean matches(DayOfWeek day) {
            return days.isEmpty() || days.contains(day.getValue());
        }

        private static int minuteOf(String hhmm, int fallback) {
            if (hhmm == null || hhmm.isBlank()) {
                return fallback;
            }
            String s = hhmm.trim();
            if (s.equals("24:00")) {
                return 24 * 60;
            }
            try {
                LocalTime t = LocalTime.parse(s);
                return t.getHour() * 60 + t.getMinute();
            } catch (DateTimeParseException e) {
                throw BizException.i18n(CommonError.BAD_REQUEST, "platform.schedule.timeFormat", hhmm);
            }
        }
    }

    public boolean always() {
        return slots.isEmpty();
    }

    public boolean active(Instant at, ZoneId zone) {
        if (slots.isEmpty()) {
            return true;
        }
        LocalDateTime local = LocalDateTime.ofInstant(at, zone);
        for (Slot s : slots) {
            if (s.covers(local)) {
                return true;
            }
        }
        return false;
    }
}

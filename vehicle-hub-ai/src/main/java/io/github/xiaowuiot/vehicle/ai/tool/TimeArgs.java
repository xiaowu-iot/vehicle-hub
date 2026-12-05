package io.github.xiaowuiot.vehicle.ai.tool;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * 工具参数里的时间。模型常给「2026-12-04 08:00」这种本地时间，也可能给 ISO 时间或只有日期，都按平台时区理解。
 */
public final class TimeArgs {

    private static final DateTimeFormatter LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd[ ]['T']HH:mm[:ss]");

    private TimeArgs() {
    }

    public static final String HINT = "时间，格式 yyyy-MM-dd HH:mm（平台时区）或 ISO-8601";

    /** 时间范围，缺省为最近 defaultSpan，最长 maxSpan。 */
    public record Range(Instant from, Instant to) {
    }

    public static Range range(JsonNode args, ZoneId zone, Instant now, Duration defaultSpan, Duration maxSpan) {
        Instant to = parse(args.path("to"), zone, true);
        Instant from = parse(args.path("from"), zone, false);
        to = to == null ? now : to;
        from = from == null ? to.minus(defaultSpan) : from;
        if (!from.isBefore(to)) {
            throw BizException.badRequest(Messages.get("ai.time.startBeforeEnd"));
        }
        if (Duration.between(from, to).compareTo(maxSpan) > 0) {
            throw BizException.badRequest(Messages.get("ai.time.maxSpan", String.valueOf(maxSpan.toDays())));
        }
        return new Range(from, to);
    }

    /**
     * @param endOfDay 只给日期时，作为结束时间取当天末尾
     */
    public static Instant parse(JsonNode node, ZoneId zone, boolean endOfDay) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        String s = node.asString("").strip();
        if (s.isEmpty()) {
            return null;
        }
        try {
            if (s.endsWith("Z") || s.matches(".*[+-]\\d{2}:\\d{2}$")) {
                return OffsetDateTime.parse(s).toInstant();
            }
            if (s.length() == 10) {
                LocalDate d = LocalDate.parse(s);
                return (endOfDay ? d.plusDays(1).atStartOfDay(zone) : d.atStartOfDay(zone)).toInstant();
            }
            return LocalDateTime.parse(s, LOCAL).atZone(zone).toInstant();
        } catch (DateTimeParseException e) {
            throw BizException.badRequest(Messages.get("ai.time.badFormat", s));
        }
    }
}

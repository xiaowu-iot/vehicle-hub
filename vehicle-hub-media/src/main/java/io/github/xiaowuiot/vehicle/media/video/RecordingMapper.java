package io.github.xiaowuiot.vehicle.media.video;

import io.github.xiaowuiot.protocol.jt1078.Jt1078Bodies;
import io.github.xiaowuiot.vehicle.media.video.VideoDtos.Recording;
import lombok.extern.slf4j.Slf4j;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 把 0x9205 的应答内容（{@code CommandReply.body()}）转成录像列表。
 * <p>
 * core 只约定应答体是「与协议无关的 Map / record」，没有固定录像列表的类型，所以这里兼容几种常见形态：
 * 协议库的 {@link Jt1078Bodies.ResourceList}、{@code List<Map>}、带 {@code items} 的 Map。
 * 终端上报的是本地时间，按业务时区换成 Instant。
 */
@Slf4j
final class RecordingMapper {

    private static final DateTimeFormatter BCD_TIME = DateTimeFormatter.ofPattern("yyMMddHHmmss");

    private final ZoneId zone;

    RecordingMapper(ZoneId zone) {
        this.zone = zone;
    }

    List<Recording> map(Object body) {
        List<Recording> list = switch (body) {
            case null -> List.of();
            case Jt1078Bodies.ResourceList r -> r.getItems().stream().map(this::of).toList();
            case Collection<?> c -> items(c);
            case Map<?, ?> m when m.get("items") instanceof Collection<?> c -> items(c);
            case Map<?, ?> m when m.get("resources") instanceof Collection<?> c -> items(c);
            default -> {
                log.warn("无法识别的录像列表应答：{}", body.getClass().getName());
                yield List.of();
            }
        };
        return list.stream().sorted(Comparator.comparing(Recording::start, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    private List<Recording> items(Collection<?> items) {
        return items.stream().map(this::item).flatMap(Optional::stream).toList();
    }

    private Optional<Recording> item(Object o) {
        return switch (o) {
            case Jt1078Bodies.Resource r -> Optional.of(of(r));
            case Recording r -> Optional.of(r);
            case Map<?, ?> m -> Optional.of(new Recording(
                    integer(m, "channel"),
                    time(first(m, "start", "startTime")),
                    time(first(m, "end", "endTime")),
                    number(first(m, "alarmFlags", "alarm")),
                    (int) number(first(m, "mediaType", "avType")),
                    integer(m, "streamType"),
                    integer(m, "storageType"),
                    number(m.get("size"))));
            case null, default -> Optional.empty();
        };
    }

    private Recording of(Jt1078Bodies.Resource r) {
        return new Recording(r.channel, time(r.start), time(r.end), r.alarm, r.avType, r.streamType, r.storageType,
                r.size);
    }

    private Instant time(Object v) {
        return switch (v) {
            case null -> null;
            case Instant i -> i;
            case LocalDateTime t -> t.atZone(zone).toInstant();
            case String s when s.length() == 12 && s.chars().allMatch(Character::isDigit) -> parse(s);
            case String s -> {
                try {
                    yield Instant.parse(s);
                } catch (DateTimeParseException e) {
                    yield null;
                }
            }
            default -> null;
        };
    }

    private Instant parse(String bcd) {
        try {
            return LocalDateTime.parse(bcd, BCD_TIME).atZone(zone).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static Object first(Map<?, ?> m, String a, String b) {
        Object v = m.get(a);
        return v != null ? v : m.get(b);
    }

    private static int integer(Map<?, ?> m, String key) {
        return (int) number(m.get(key));
    }

    private static long number(Object v) {
        return switch (v) {
            case Number n -> n.longValue();
            case String s when !s.isBlank() && s.chars().allMatch(Character::isDigit) -> Long.parseLong(s);
            case null, default -> 0;
        };
    }
}

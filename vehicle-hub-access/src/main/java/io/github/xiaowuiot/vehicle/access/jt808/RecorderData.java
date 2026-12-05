package io.github.xiaowuiot.vehicle.access.jt808;

import io.github.xiaowuiot.protocol.gb19056.Gb19056;
import io.github.xiaowuiot.protocol.gb19056.Gb19056Blocks;
import io.github.xiaowuiot.vehicle.access.support.Values;

import java.util.Map;
import java.util.Objects;

/**
 * 0x0700 数据块（完整的 GB/T 19056 上行数据包）→ 事件里的数据。
 * <p>
 * 记录仪回的数据经常不规范（校验错、长度不符、出错应答），解析失败不丢数据：把原因和原始十六进制带出去，
 * 由使用方决定怎么展示，不影响 808 这一层的应答。
 */
public final class RecorderData {

    private RecorderData() {
    }

    public static Map<String, Object> parse(byte[] packet) {
        try {
            Gb19056.Packet p = Gb19056.parse(packet);
            Object parsed = Gb19056Blocks.parse(p.getCmd(), p.getData());
            return switch (parsed) {
                case null -> Map.of("raw", Values.hex(p.getData()));
                case Map<?, ?> m -> Values.immutableMap(m);
                default -> Map.of("records", Values.immutable(parsed));
            };
        } catch (RuntimeException e) {
            return Map.of("error", Objects.requireNonNullElse(e.getMessage(), e.getClass().getSimpleName()),
                    "raw", Values.hex(packet));
        }
    }
}

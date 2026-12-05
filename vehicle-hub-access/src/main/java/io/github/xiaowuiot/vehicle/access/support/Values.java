package io.github.xiaowuiot.vehicle.access.support;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.time.temporal.TemporalAccessor;
import java.util.Collection;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 协议库对象 → 事件里可以放心共享的不可变值。
 * <p>
 * 事件会被多个订阅者并发读取，所以不能把协议库返回的可变集合、字节数组直接放进去：
 * 集合深拷贝成不可变的，字节数组转十六进制，{@code null} 值去掉（{@code Map.copyOf} 不接受 null）。
 */
public final class Values {

    private static final HexFormat HEX = HexFormat.of().withUpperCase();

    private Values() {
    }

    public static String hex(byte[] bytes) {
        return bytes == null ? "" : HEX.formatHex(bytes);
    }

    public static byte[] fromHex(String hex) {
        return HEX.parseHex(hex.replace(" ", ""));
    }

    /** 深拷贝成不可变结构；认不出的对象用 {@code toString()}。 */
    public static Object immutable(Object value) {
        return switch (value) {
            case null -> null;
            case String s -> s;
            case Number n -> n;
            case Boolean b -> b;
            case Enum<?> e -> e.name();
            case byte[] bytes -> hex(bytes);
            case TemporalAccessor t -> t.toString();
            case Map<?, ?> m -> immutableMap(m);
            case Collection<?> c -> c.stream().map(Values::immutable).filter(Objects::nonNull).toList();
            default -> value.toString();
        };
    }

    /** Map 深拷贝：保持原有顺序（便于阅读），键一律转字符串，去掉 null 值。 */
    public static Map<String, Object> immutableMap(Map<?, ?> map) {
        if (map == null || map.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> copy = LinkedHashMap.newLinkedHashMap(map.size());
        map.forEach((k, v) -> {
            Object value = immutable(v);
            if (k != null && value != null) {
                copy.put(String.valueOf(k), value);
            }
        });
        return Collections.unmodifiableMap(copy);
    }

    @SuppressWarnings("unchecked")
    public static List<Object> immutableList(Collection<?> list) {
        return (List<Object>) immutable(list);
    }

    /** {@code /1.2.3.4:5678} → {@code 1.2.3.4:5678}。 */
    public static String address(SocketAddress address) {
        if (address instanceof InetSocketAddress inet) {
            String host = inet.getAddress() != null ? inet.getAddress().getHostAddress() : inet.getHostString();
            return host + ":" + inet.getPort();
        }
        return String.valueOf(address);
    }
}

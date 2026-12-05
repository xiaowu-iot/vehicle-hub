package io.github.xiaowuiot.vehicle.platform.sensor;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 按模板从原始字节里取值。纯函数、无状态，越界的字段跳过（终端固件版本不同，数据长度常常不一致）。
 */
public final class SensorParser {

    private SensorParser() {
    }

    /**
     * @param fields   模板的全部字段，只用 source + selector 匹配的那些
     * @param data     原始数据
     */
    public static Map<String, Object> parse(List<SensorField> fields, SensorField.Source source, int selector,
                                            byte[] data) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (SensorField f : fields) {
            if (f.source() != source || f.selector() != selector) {
                continue;
            }
            int len = f.byteLength();
            if (len <= 0 || f.offset() + len > data.length) {
                continue;
            }
            out.put(f.key(), read(f, data, f.offset(), len));
        }
        return out;
    }

    /** 附加信息已经被接入层解析成数字时，直接按倍率换算。 */
    public static Map<String, Object> parseNumber(List<SensorField> fields, int selector, Number value) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (SensorField f : fields) {
            if (f.source() == SensorField.Source.EXTRA && f.selector() == selector && f.type().numeric()
                    && f.offset() == 0) {
                out.put(f.key(), scale(value.doubleValue(), f));
            }
        }
        return out;
    }

    static Object read(SensorField f, byte[] d, int off, int len) {
        return switch (f.type()) {
            case U8 -> number(d[off] & 0xFF, f);
            case I8 -> number(d[off], f);
            case U16 -> number(((d[off] & 0xFF) << 8) | (d[off + 1] & 0xFF), f);
            case I16 -> number((short) (((d[off] & 0xFF) << 8) | (d[off + 1] & 0xFF)), f);
            case U32 -> number(u32(d, off), f);
            case I32 -> number((int) u32(d, off), f);
            case FLOAT -> scale(Float.intBitsToFloat((int) u32(d, off)), f);
            case BIT -> ((d[off] >> (f.bit() == null ? 0 : f.bit())) & 1) == 1;
            case BCD -> bcd(d, off, len);
            case ASCII -> new String(d, off, len, StandardCharsets.US_ASCII).replace("\u0000", "").trim();
            case HEX -> HexFormat.of().withUpperCase().formatHex(d, off, off + len);
        };
    }

    /** 没有换算的整数保持整数，有换算的保留 4 位小数。 */
    private static Object number(long raw, SensorField f) {
        if (f.factor() == 1.0 && f.shift() == 0.0) {
            return raw;
        }
        return scale(raw, f);
    }

    private static double scale(double raw, SensorField f) {
        double v = raw * f.factor() + f.shift();
        return Double.isFinite(v) ? BigDecimal.valueOf(v).setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().doubleValue() : v;
    }

    private static long u32(byte[] d, int off) {
        return ((long) (d[off] & 0xFF) << 24) | ((d[off + 1] & 0xFF) << 16) | ((d[off + 2] & 0xFF) << 8) | (d[off + 3] & 0xFF);
    }

    private static String bcd(byte[] d, int off, int len) {
        StringBuilder sb = new StringBuilder(len * 2);
        for (int i = off; i < off + len; i++) {
            sb.append((d[i] >> 4) & 0x0F).append(d[i] & 0x0F);
        }
        return sb.toString();
    }

    /** 十六进制字符串转字节，允许空格；不合法返回 null。 */
    public static byte[] fromHex(String hex) {
        if (hex == null) {
            return null;
        }
        String s = hex.replace(" ", "").toLowerCase(Locale.ROOT);
        if (s.startsWith("0x")) {
            s = s.substring(2);
        }
        try {
            return s.length() % 2 == 0 ? HexFormat.of().parseHex(s) : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}

package io.github.xiaowuiot.vehicle.platform.sensor;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 传感器模板里的一个字段：从哪段数据（0x0900 透传的某个类型，或位置附加信息的某个 ID）的哪几个字节取值、怎么换算。
 * 多字节整数按 808 的约定为大端。
 *
 * @param key      结果里的键，如 {@code temp1}
 * @param name     显示名，如「冷藏温度 1」
 * @param source   数据来源
 * @param selector 透传类型（source=PASS_THROUGH）或附加信息 ID（source=EXTRA）
 * @param offset   起始字节
 * @param length   字节数（BIT 类型忽略，按 1 字节）；ASCII / BCD / HEX 必填，数值类型按类型推断时可填 0
 * @param type     字段类型
 * @param scale    倍率：结果 = 原始值 × scale + addend
 * @param addend   偏移量（温度常见 -40）
 * @param unit     单位
 * @param bit      BIT 类型的位序号 0~7
 */
public record SensorField(
        @NotBlank @Size(max = 32) @Pattern(regexp = "[A-Za-z][A-Za-z0-9_]*") String key,
        @NotBlank @Size(max = 32) String name,
        @NotNull Source source,
        @Min(0) int selector,
        @Min(0) @Max(4096) int offset,
        @Min(0) @Max(256) int length,
        @NotNull Type type,
        Double scale,
        Double addend,
        @Size(max = 16) String unit,
        @Min(0) @Max(7) Integer bit) {

    public enum Source {
        /** 0x0900 数据上行透传 */
        PASS_THROUGH,
        /** 0x0200 位置附加信息 */
        EXTRA
    }

    public enum Type {
        U8(1), I8(1), U16(2), I16(2), U32(4), I32(4), FLOAT(4), BIT(1), BCD(0), ASCII(0), HEX(0);

        final int width;

        Type(int width) {
            this.width = width;
        }

        boolean numeric() {
            return width > 0 && this != BIT;
        }
    }

    /** 实际要读的字节数。 */
    int byteLength() {
        return type.width > 0 ? type.width : length;
    }

    double factor() {
        return scale == null ? 1.0 : scale;
    }

    double shift() {
        return addend == null ? 0.0 : addend;
    }
}

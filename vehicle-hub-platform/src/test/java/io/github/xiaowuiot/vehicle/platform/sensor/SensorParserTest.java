package io.github.xiaowuiot.vehicle.platform.sensor;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SensorParserTest {

    private static SensorField field(String key, SensorField.Source source, int selector, int offset, int length,
                                     SensorField.Type type, Double scale, Double addend, Integer bit) {
        return new SensorField(key, key, source, selector, offset, length, type, scale, addend, null, bit);
    }

    @Test
    void parsesBigEndianNumbersWithScaleAndOffset() {
        // 温度原始值 0x00FA = 250，×0.1 - 40 = -15.0；湿度 0x37 = 55；门磁 bit2 = 1；载重 0x00012345 kg
        byte[] data = {0x00, (byte) 0xFA, 0x37, 0b0000_0100, 0x00, 0x01, 0x23, 0x45};
        List<SensorField> fields = List.of(
                field("temp", SensorField.Source.PASS_THROUGH, 0xF1, 0, 0, SensorField.Type.U16, 0.1, -40.0, null),
                field("humidity", SensorField.Source.PASS_THROUGH, 0xF1, 2, 0, SensorField.Type.U8, null, null, null),
                field("door", SensorField.Source.PASS_THROUGH, 0xF1, 3, 0, SensorField.Type.BIT, null, null, 2),
                field("load", SensorField.Source.PASS_THROUGH, 0xF1, 4, 0, SensorField.Type.U32, null, null, null),
                field("other", SensorField.Source.PASS_THROUGH, 0xF2, 0, 0, SensorField.Type.U8, null, null, null));

        Map<String, Object> values = SensorParser.parse(fields, SensorField.Source.PASS_THROUGH, 0xF1, data);

        assertThat(values).containsEntry("temp", -15.0)
                .containsEntry("humidity", 55L)
                .containsEntry("door", true)
                .containsEntry("load", 0x12345L)
                .doesNotContainKey("other");
    }

    @Test
    void signedTypesAndStrings() {
        byte[] data = {(byte) 0xFF, (byte) 0x9C, 0x12, 0x34, 'A', 'B', 0, 0};
        List<SensorField> fields = List.of(
                field("i16", SensorField.Source.EXTRA, 0xE1, 0, 0, SensorField.Type.I16, null, null, null),
                field("bcd", SensorField.Source.EXTRA, 0xE1, 2, 2, SensorField.Type.BCD, null, null, null),
                field("text", SensorField.Source.EXTRA, 0xE1, 4, 4, SensorField.Type.ASCII, null, null, null),
                field("hex", SensorField.Source.EXTRA, 0xE1, 0, 2, SensorField.Type.HEX, null, null, null));

        Map<String, Object> values = SensorParser.parse(fields, SensorField.Source.EXTRA, 0xE1, data);

        assertThat(values).containsEntry("i16", -100L)
                .containsEntry("bcd", "1234")
                .containsEntry("text", "AB")
                .containsEntry("hex", "FF9C");
    }

    @Test
    void skipsFieldsBeyondDataLength() {
        List<SensorField> fields = List.of(
                field("far", SensorField.Source.PASS_THROUGH, 1, 10, 0, SensorField.Type.U16, null, null, null));
        assertThat(SensorParser.parse(fields, SensorField.Source.PASS_THROUGH, 1, new byte[4])).isEmpty();
    }

    @Test
    void numberExtrasAreScaledDirectly() {
        List<SensorField> fields = List.of(
                field("fuel", SensorField.Source.EXTRA, 0x02, 0, 0, SensorField.Type.U16, 0.1, null, null));
        assertThat(SensorParser.parseNumber(fields, 0x02, 523)).containsEntry("fuel", 52.3);
    }

    @Test
    void hexDecoding() {
        assertThat(SensorParser.fromHex("0x00 FA")).containsExactly(0x00, 0xFA);
        assertThat(SensorParser.fromHex("ABC")).isNull();
        assertThat(SensorParser.fromHex("zz")).isNull();
    }
}

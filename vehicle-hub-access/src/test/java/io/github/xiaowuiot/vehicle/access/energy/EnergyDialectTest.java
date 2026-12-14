package io.github.xiaowuiot.vehicle.access.energy;

import io.github.xiaowuiot.protocol.gb32960.Hj1239;
import io.github.xiaowuiot.protocol.gb32960.Hj1322;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** HJ 1239 / HJ 1322 实时信息 → 平台数据：采集时间、轨迹点时间、经纬度范围、无效值。 */
class EnergyDialectTest {

    private static final LocalDateTime SENT = LocalDateTime.of(2026, 12, 14, 10, 0, 30);
    private static final LocalDateTime STREAM_AT = LocalDateTime.of(2026, 12, 14, 10, 0, 10);
    private static final LocalDateTime OBD_AT = LocalDateTime.of(2026, 12, 14, 10, 0, 20);

    @Test
    void hj1239UsesCollectTimesNotSendTime() {
        Hj1239.Realtime r = new Hj1239.Realtime();
        r.time = SENT;
        r.obd = new Hj1239.Obd();
        r.obd.time = OBD_AT;
        r.stream = new Hj1239.Stream();
        r.stream.time = STREAM_AT;
        r.stream.speed = 40.0;
        r.stream.location = Hj1239.Location.of(113.95, 22.53, 1234.5);

        EnergyDialect.Realtime out = EnergyDialect.HJ1239.decodeRealtime(r.encode());

        assertThat(out.collectedAt()).as("各信息体采集时间里最新的").isEqualTo(OBD_AT);
        assertThat(out.fix()).isNotNull();
        assertThat(out.fix().time()).as("位置在 DPF/SCR 数据流里，用这条数据流的采集时间").isEqualTo(STREAM_AT);
        assertThat(out.fix().speed()).isEqualTo(40.0);
        assertThat(out.fix().mileage()).isEqualTo(1234.5);
    }

    @Test
    void hj1322PositionUsesSendTime() {
        Hj1322.Realtime r = new Hj1322.Realtime();
        r.time = SENT;
        r.position = Hj1322.Position.of(113.95, 22.53);
        r.stream = new Hj1322.Stream();
        r.stream.time = STREAM_AT;

        EnergyDialect.Realtime out = EnergyDialect.HJ1322.decodeRealtime(r.encode());

        assertThat(out.collectedAt()).isEqualTo(STREAM_AT);
        assertThat(out.fix().time()).as("HJ 1322 的定位信息没有单独的采集时间").isEqualTo(SENT);
    }

    @Test
    void outOfRangeCoordinatesMakeNoTrackPoint() {
        assertThat(EnergyDialect.validFix(113.9, 22.5)).isTrue();
        assertThat(EnergyDialect.validFix(-73.9, -40.7)).isTrue();
        assertThat(EnergyDialect.validFix(0, 0)).isFalse();
        assertThat(EnergyDialect.validFix(4294.96, 22.5)).isFalse();
        assertThat(EnergyDialect.validFix(113.9, 95)).isFalse();

        Hj1322.Realtime r = new Hj1322.Realtime();
        r.time = SENT;
        r.position = Hj1322.Position.of(200.0, 22.5);
        assertThat(EnergyDialect.HJ1322.decodeRealtime(r.encode()).fix()).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void invalidFaultCountAndUnparsedTailAreKept() {
        Hj1322.Realtime r = new Hj1322.Realtime();
        r.time = SENT;
        r.position = Hj1322.Position.of(113.9, 22.5);
        r.diag = new Hj1322.Diag();
        r.diag.faultCountInvalid = true;
        byte[] std = r.encode();
        byte[] custom = java.util.Arrays.copyOf(std, std.length + 5);
        custom[std.length] = (byte) 0x90;

        Map<String, Object> data = EnergyDialect.HJ1322.decodeRealtime(custom).data();

        assertThat((Map<String, Object>) data.get("diag")).containsEntry("faultCountInvalid", true);
        assertThat(data).containsEntry("unparsed", 5).containsEntry("unparsedType", 0x90);

        r.diag.faultCountInvalid = false;
        Map<String, Object> zero = EnergyDialect.HJ1322.decodeRealtime(r.encode()).data();
        assertThat((Map<String, Object>) zero.get("diag")).doesNotContainKey("faultCountInvalid");
        assertThat(zero).doesNotContainKey("unparsed");
    }
}

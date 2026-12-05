package io.github.xiaowuiot.vehicle.access.jt808;

import io.github.xiaowuiot.protocol.adas.ActiveSafetyExtension;
import io.github.xiaowuiot.protocol.adas.AdasAlarm;
import io.github.xiaowuiot.protocol.adas.AlarmMark;
import io.github.xiaowuiot.protocol.adas.Dialect;
import io.github.xiaowuiot.protocol.adas.DsmAlarm;
import io.github.xiaowuiot.protocol.adas.SafetyAlarm;
import io.github.xiaowuiot.protocol.jt808.MessageId;
import io.github.xiaowuiot.protocol.jt808.body.AreaAlarmInfo;
import io.github.xiaowuiot.protocol.jt808.body.Location;
import io.github.xiaowuiot.vehicle.access.TestSupport;
import io.github.xiaowuiot.vehicle.access.adas.AlarmKeys;
import io.github.xiaowuiot.vehicle.core.model.Position;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class LocationTranslatorTest {

    private static final Instant RECEIVED = Instant.parse("2026-12-04T02:00:00Z");
    private static final LocalDateTime BEIJING_8AM = LocalDateTime.of(2026, 12, 4, 8, 0, 0);

    private final LocationTranslator translator = new LocationTranslator(ZoneId.of("Asia/Shanghai"));

    @BeforeAll
    static void register() {
        TestSupport.registerExtensions();
    }

    private static Location decoded(Location l) {
        return TestSupport.roundTrip(MessageId.LOCATION, l).getBody();
    }

    @Test
    void basicFieldsAndBeijingTime() {
        Location l = decoded(new Location().setLatitude(22.54321).setLongitude(114.0579).setAltitude(35).setSpeed(60.5)
                .setDirection(271).setTime(BEIJING_8AM).setAlarm(1).setStatus(0b11));

        Position p = translator.toPosition(l, RECEIVED);

        assertThat(p.lat()).isCloseTo(22.54321, within(1e-6));
        assertThat(p.lng()).isCloseTo(114.0579, within(1e-6));
        assertThat(p.altitude()).isEqualTo(35);
        assertThat(p.speed()).isEqualTo(60.5);
        assertThat(p.direction()).isEqualTo(271);
        // 北京时间 08:00 = UTC 00:00
        assertThat(p.gpsTime()).isEqualTo(Instant.parse("2026-12-04T00:00:00Z"));
        assertThat(p.alarmBit(0)).isTrue();
        assertThat(p.accOn()).isTrue();
        assertThat(p.located()).isTrue();
    }

    @Test
    void southWestHemisphereKeepsSign() {
        Position p = translator.toPosition(decoded(new Location().setLatitude(-33.8688).setLongitude(-70.6693)
                .setTime(BEIJING_8AM)), RECEIVED);
        assertThat(p.lat()).isCloseTo(-33.8688, within(1e-6));
        assertThat(p.lng()).isCloseTo(-70.6693, within(1e-6));
    }

    @Test
    void zeroTimeFallsBackToReceivedTime() {
        Position p = translator.toPosition(decoded(new Location().setLatitude(22.5).setLongitude(114.0)), RECEIVED);
        assertThat(p.gpsTime()).isEqualTo(RECEIVED);
    }

    @Test
    void promotedExtrasAndOthersByHexId() {
        Location l = decoded(new Location().setLatitude(22.5).setLongitude(114.0).setTime(BEIJING_8AM)
                .putExtra(Location.EXTRA_MILEAGE, 123_456L)
                .putExtra(Location.EXTRA_FUEL, 456L)
                .putExtra(Location.EXTRA_RECORDER_SPEED, 605L)
                .putExtra(Location.EXTRA_NETWORK_SIGNAL, 25L)
                .putExtra(Location.EXTRA_SATELLITES, 12L)
                .putExtra(Location.EXTRA_SIGNAL_STATUS, 7L)
                .putExtra(AreaAlarmInfo.ID, new AreaAlarmInfo(AreaAlarmInfo.POLYGON, 9, AreaAlarmInfo.EXIT))
                .putExtra(0xE1, new byte[]{1, 2, 3}));

        Position p = translator.toPosition(l, RECEIVED);

        assertThat(p.mileage()).isEqualTo(12_345.6);
        assertThat(p.fuel()).isEqualTo(45.6);
        assertThat(p.recorderSpeed()).isEqualTo(60.5);
        assertThat(p.signal()).isEqualTo(25);
        assertThat(p.satellites()).isEqualTo(12);
        // 有专用字段的不再重复放进 extras
        assertThat(p.extras()).doesNotContainKeys("0x01", "0x02", "0x03", "0x30", "0x31");
        assertThat(p.extras()).containsEntry("0x25", 7L)
                .containsEntry("0xE1", "010203")
                .containsEntry("0x12", Map.of("areaType", AreaAlarmInfo.POLYGON, "areaId", 9L,
                        "direction", AreaAlarmInfo.EXIT));
    }

    @Test
    void adasAlarmBecomesSafetyAlarmNotExtra() {
        LocalDateTime alarmTime = BEIJING_8AM.minusSeconds(3);
        AlarmMark mark = new AlarmMark("T000001", alarmTime, 0, 3);
        AdasAlarm adas = new AdasAlarm().front(50, 12).base(1001, SafetyAlarm.FLAG_START, AdasAlarm.FORWARD_COLLISION,
                2, 60, 22.5, 114.0, alarmTime, mark);
        Location l = decoded(new Location().setLatitude(22.5).setLongitude(114.0).setTime(BEIJING_8AM)
                .putExtra(ActiveSafetyExtension.EXTRA_ADAS, adas));

        assertThat(translator.toPosition(l, RECEIVED).extras()).doesNotContainKey("0x64");
        List<io.github.xiaowuiot.vehicle.core.model.SafetyAlarm> alarms = translator.safetyAlarms(l, RECEIVED);

        assertThat(alarms).singleElement().satisfies(a -> {
            assertThat(a.category()).isEqualTo(io.github.xiaowuiot.vehicle.core.model.SafetyAlarm.Category.ADAS);
            assertThat(a.typeCode()).isEqualTo(AdasAlarm.FORWARD_COLLISION);
            assertThat(a.typeName()).isEqualTo("前向碰撞报警");
            assertThat(a.level()).isEqualTo(2);
            assertThat(a.status()).isEqualTo(SafetyAlarm.FLAG_START);
            assertThat(a.alarmId()).isEqualTo(1001);
            assertThat(a.attachmentCount()).isEqualTo(3);
            assertThat(a.dialect()).isEqualTo("SU");
            assertThat(a.occurredAt()).isEqualTo(Instant.parse("2026-12-03T23:59:57Z"));
            assertThat(a.details()).containsEntry("frontSpeed", 50).containsEntry("frontDistance", 12);
            // 报警标识号还原回去，和终端上报的一致
            AlarmMark back = AlarmKeys.decode(a.alarmKey());
            assertThat(back.getTerminalId()).isEqualTo("T000001");
            assertThat(back.getTime()).isEqualTo(alarmTime);
            assertThat(back.getAttachmentCount()).isEqualTo(3);
        });
    }

    @Test
    void guangdongDialectIsRecognized() {
        AlarmMark mark = new AlarmMark(Dialect.GUANGDONG, "GD-TERMINAL-0000000000000001", BEIJING_8AM, 1, 2);
        DsmAlarm dsm = new DsmAlarm().fatigue(7).base(5, SafetyAlarm.FLAG_START, DsmAlarm.FATIGUE, 1, 40, 22.5,
                114.0, BEIJING_8AM, mark);
        Location l = decoded(new Location().setLatitude(22.5).setLongitude(114.0).setTime(BEIJING_8AM)
                .putExtra(ActiveSafetyExtension.EXTRA_DSM, dsm));

        io.github.xiaowuiot.vehicle.core.model.SafetyAlarm a = translator.safetyAlarms(l, RECEIVED).getFirst();

        assertThat(a.category()).isEqualTo(io.github.xiaowuiot.vehicle.core.model.SafetyAlarm.Category.DSM);
        assertThat(a.dialect()).isEqualTo("GD");
        assertThat(a.details()).containsEntry("fatigueLevel", 7);
        assertThat(AlarmKeys.decode(a.alarmKey()).getDialect()).isEqualTo(Dialect.GUANGDONG);
    }
}

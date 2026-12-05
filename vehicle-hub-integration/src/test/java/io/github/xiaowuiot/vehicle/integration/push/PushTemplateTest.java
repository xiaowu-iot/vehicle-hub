package io.github.xiaowuiot.vehicle.integration.push;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.geo.CoordinateSystem;
import io.github.xiaowuiot.vehicle.core.geo.GeoPoint;
import io.github.xiaowuiot.vehicle.core.model.AlarmInfo;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.integration.push.PushTemplate.CoordinateUnit;
import io.github.xiaowuiot.vehicle.integration.push.PushTemplate.FieldMapping;
import io.github.xiaowuiot.vehicle.integration.push.PushTemplate.Format;
import io.github.xiaowuiot.vehicle.integration.push.PushTemplate.Naming;
import io.github.xiaowuiot.vehicle.integration.push.PushTemplate.TimeFormat;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PushTemplateTest {

    private static final Instant NOW = Instant.parse("2026-12-05T02:30:00Z");
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final DeviceRef CAR = new DeviceRef("13800138000", 1L, 100L, "粤B12345", 2, null, 7L);
    private static final double LNG = 114.057865;
    private static final double LAT = 22.543096;

    private static Map<String, Object> location() {
        Position p = Position.builder().lng(LNG).lat(LAT).speed(62.456).direction(90).gpsTime(NOW).mileage(1234.567)
                .statusFlags(3).build();
        return StandardMessages.withId(StandardMessages.render(new HubEvent.LocationReported(CAR, p, false, NOW)), 99);
    }

    private static Format format(CoordinateSystem cs, CoordinateUnit unit, Integer coordScale, Integer numberScale,
                                 TimeFormat time, Naming naming) {
        return new Format(cs, unit, coordScale, numberScale, time, null, naming);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Map<String, Object> m) {
        return (Map<String, Object>) m.get("data");
    }

    @Test
    void convertsCoordinatesToGcj02AndBd09() {
        GeoPoint gcj = CoordinateSystem.WGS84.convert(new GeoPoint(LNG, LAT), CoordinateSystem.GCJ02);
        GeoPoint bd = CoordinateSystem.WGS84.convert(new GeoPoint(LNG, LAT), CoordinateSystem.BD09);

        var amap = new PushTemplate(null, format(CoordinateSystem.GCJ02, null, null, null, null, null));
        Map<String, Object> out = data(amap.compile().apply(location()));
        assertThat(out.get("lng")).isEqualTo(gcj.lng());
        assertThat(out.get("lat")).isEqualTo(gcj.lat());
        // 深圳的 GCJ-02 偏移在几百米量级
        assertThat(Math.abs(gcj.lng() - LNG)).isBetween(0.001, 0.01);

        var baidu = new PushTemplate(null, format(CoordinateSystem.BD09, null, 6, null, null, null));
        out = data(baidu.compile().apply(location()));
        assertThat(out.get("lng")).isEqualTo(Math.round(bd.lng() * 1e6) / 1e6);
        assertThat(out.get("lat")).isEqualTo(Math.round(bd.lat() * 1e6) / 1e6);
    }

    @Test
    void convertsNestedPositionsAndSkipsUnlocated() {
        Position p = Position.builder().lng(LNG).lat(LAT).gpsTime(NOW).build();
        AlarmInfo alarm = new AlarmInfo(5L, CAR, AlarmInfo.Source.PLATFORM, "OVERSPEED", "超速", 2, p, NOW, null, null);
        Map<String, Object> standard = StandardMessages.withId(StandardMessages.render(new HubEvent.AlarmRaised(alarm, NOW)), 1);
        var t = new PushTemplate(null, format(CoordinateSystem.GCJ02, CoordinateUnit.MICRO_DEGREE, null, null, null, null));
        @SuppressWarnings("unchecked")
        Map<String, Object> position = (Map<String, Object>) data(t.compile().apply(standard)).get("position");
        GeoPoint gcj = CoordinateSystem.WGS84.convert(new GeoPoint(LNG, LAT), CoordinateSystem.GCJ02);
        assertThat(position.get("lng")).isEqualTo(Math.round(gcj.lng() * 1_000_000));

        // 没定位的 0,0 不偏移
        Map<String, Object> zero = Map.of("id", "1", "data", Map.of("lng", 0.0, "lat", 0.0));
        assertThat(data(t.compile().apply(zero))).containsEntry("lng", 0L).containsEntry("lat", 0L);
    }

    @Test
    void roundsNumbersButKeepsIntegers() {
        var t = new PushTemplate(null, format(null, null, null, 1, null, null));
        Map<String, Object> out = data(t.compile().apply(location()));
        assertThat(out.get("speed")).isEqualTo(62.5);
        assertThat(out.get("mileage")).isEqualTo(1234.6);
        assertThat(out.get("direction")).isEqualTo(90);
        // 经纬度不受「其他小数」影响
        assertThat(out.get("lng")).isEqualTo(LNG);

        var zero = new PushTemplate(null, format(null, null, 2, 0, null, null));
        out = data(zero.compile().apply(location()));
        assertThat(out.get("speed")).isEqualTo(62L);
        assertThat(out.get("lng")).isEqualTo(114.06);
    }

    @Test
    void formatsTimes() {
        Map<String, Object> standard = location();
        assertThat(new PushTemplate(null, format(null, null, null, null, TimeFormat.DATETIME, null))
                .compile(SHANGHAI).apply(standard)).containsEntry("occurredAt", "2026-12-05 10:30:00");
        assertThat(new PushTemplate(null, format(null, null, null, null, TimeFormat.ISO_OFFSET, null))
                .compile(SHANGHAI).apply(standard)).containsEntry("occurredAt", "2026-12-05T10:30+08:00");
        Map<String, Object> millis = new PushTemplate(null, format(null, null, null, null, TimeFormat.EPOCH_MILLIS, null))
                .compile(SHANGHAI).apply(standard);
        assertThat(millis).containsEntry("occurredAt", NOW.toEpochMilli());
        assertThat(data(millis)).containsEntry("gpsTime", NOW.toEpochMilli());
        assertThat(new PushTemplate(null, format(null, null, null, null, TimeFormat.EPOCH_SECONDS, null))
                .compile(SHANGHAI).apply(standard)).containsEntry("occurredAt", NOW.getEpochSecond());

        // 模板里指定的时区优先于业务时区
        var hanoi = new PushTemplate(null, new Format(null, null, null, null, TimeFormat.DATETIME, "Asia/Ho_Chi_Minh", null));
        assertThat(hanoi.compile(SHANGHAI).apply(standard)).containsEntry("occurredAt", "2026-12-05 09:30:00");
        assertThatThrownBy(() -> new PushTemplate(null, new Format(null, null, null, null, TimeFormat.DATETIME, "Mars/Base", null)).compile())
                .isInstanceOf(BizException.class);
    }

    @SuppressWarnings("unchecked")
    @Test
    void renamesStandardKeys() {
        Map<String, Object> snake = new PushTemplate(null, format(null, null, null, null, null, Naming.SNAKE))
                .compile().apply(location());
        assertThat(snake).containsKeys("id", "type", "occurred_at", "device", "data");
        assertThat((Map<String, Object>) snake.get("device")).containsEntry("plate_no", "粤B12345").containsKey("terminal_id");
        assertThat(data(snake)).containsKeys("gps_time", "status_flags");

        Map<String, Object> pascal = new PushTemplate(null, format(null, null, null, null, null, Naming.PASCAL))
                .compile().apply(location());
        assertThat(pascal).containsKeys("Id", "OccurredAt");
    }

    @Test
    void fieldMappingWithConstantsAndPerFieldScale() {
        var t = new PushTemplate(List.of(
                new FieldMapping("device.plateNo", "vehicle.plate"),
                new FieldMapping("data.lng", "vehicle.lon"),
                new FieldMapping("data.speed", "vehicle.speed", null, 0),
                new FieldMapping("data.gpsTime", "time"),
                new FieldMapping(null, "platformCode", "SZ-001", null),
                new FieldMapping("", "version", 2, null)),
                format(CoordinateSystem.GCJ02, null, 6, null, TimeFormat.DATETIME, Naming.SNAKE));
        Map<String, Object> out = t.compile(SHANGHAI).apply(location());
        assertThat(out).containsOnlyKeys("id", "vehicle", "time", "platformCode", "version");
        assertThat(out).containsEntry("time", "2026-12-05 10:30:00").containsEntry("platformCode", "SZ-001")
                .containsEntry("version", 2);
        @SuppressWarnings("unchecked")
        Map<String, Object> vehicle = (Map<String, Object>) out.get("vehicle");
        GeoPoint gcj = CoordinateSystem.WGS84.convert(new GeoPoint(LNG, LAT), CoordinateSystem.GCJ02);
        assertThat(vehicle).containsEntry("plate", "粤B12345").containsEntry("speed", 62L)
                .containsEntry("lon", Math.round(gcj.lng() * 1e6) / 1e6);
    }

    @Test
    void doesNotMutateSharedStandardMessage() {
        Map<String, Object> standard = location();
        String before = standard.toString();
        new PushTemplate(null, format(CoordinateSystem.BD09, CoordinateUnit.MICRO_DEGREE, null, 0,
                TimeFormat.EPOCH_MILLIS, Naming.SNAKE)).compile().apply(standard);
        assertThat(standard.toString()).isEqualTo(before);
    }

    @Test
    void rejectsBadMappings() {
        assertThatThrownBy(() -> new PushTemplate(List.of(new FieldMapping(null, null, "x", null))).compile())
                .isInstanceOf(BizException.class).hasMessageContaining("输出字段名");
        assertThatThrownBy(() -> new PushTemplate(List.of(new FieldMapping(" ", "a"))).compile())
                .isInstanceOf(BizException.class).hasMessageContaining("源字段或固定值");
        assertThatThrownBy(() -> new PushTemplate(List.of(new FieldMapping(null, "a", Map.of("k", 1), null))).compile())
                .isInstanceOf(BizException.class).hasMessageContaining("固定值");
    }

    @Test
    void standardTemplateIsIdentityAndJsonCompatible() {
        assertThat(new PushTemplate(null, null).isStandard()).isTrue();
        assertThat(new PushTemplate(null, Format.STANDARD).compile()).isSameAs(UnaryOperator.identity());

        JsonMapper json = JsonMapper.builder().build();
        // 旧数据只有 fields
        PushTemplate old = json.readValue("{\"fields\":[{\"source\":\"device.plateNo\",\"target\":\"plate\"}]}", PushTemplate.class);
        assertThat(old.fields()).containsExactly(new FieldMapping("device.plateNo", "plate"));
        assertThat(old.format().isStandard()).isTrue();

        PushTemplate full = new PushTemplate(List.of(new FieldMapping(null, "code", "A1", null)),
                new Format(CoordinateSystem.BD09, CoordinateUnit.DEGREE, 6, 2, TimeFormat.DATETIME, "Asia/Shanghai", Naming.SNAKE));
        assertThat(json.readValue(json.writeValueAsString(full), PushTemplate.class)).isEqualTo(full);
    }
}

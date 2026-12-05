package io.github.xiaowuiot.vehicle.integration.jt809;

import io.github.xiaowuiot.protocol.jt809.Jt809Config;
import io.github.xiaowuiot.protocol.jt809.Jt809Message;
import io.github.xiaowuiot.protocol.jt809.body.ExgMsg;
import io.github.xiaowuiot.protocol.jt809.body.LinkBodies;
import io.github.xiaowuiot.protocol.jt809.body.VehicleMsg;
import io.github.xiaowuiot.protocol.jt809.codec.Jt809Codecs;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.integration.jt809.codec.Jt809Ext;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 协议库没有的子业务：经协议库完整编解码（含加密）一遍，再由模块补解析，字段要一致。
 */
class Jt809ExtTest {

    private static final Instant T = Instant.parse("2026-12-04T00:30:00Z");

    private static Jt809Message roundTrip(Jt809Message msg, Jt809Config config) {
        ByteBuf out = Unpooled.buffer();
        Jt809Codecs.Encoder.encode(msg, config, out);
        EmbeddedChannel ch = new EmbeddedChannel(new ChannelInitializer<EmbeddedChannel>() {
            @Override
            protected void initChannel(EmbeddedChannel c) {
                Jt809Codecs.addTo(c.pipeline(), config);
            }
        });
        ch.writeInbound(out);
        return ch.readInbound();
    }

    @ParameterizedTest(name = "加密 {0}")
    @ValueSource(booleans = {false, true})
    void controlSubBusinessesRoundTrip(boolean encrypt) {
        Jt809Config config = new Jt809Config(10001, encrypt, 10_000_000, 20_000_000, 30_000_000);
        var cases = Map.<Integer, Object>of(
                Jt809Ext.CTRL_MONITOR_REQ, new Jt809Ext.MonitorReq("13900001111"),
                Jt809Ext.CTRL_TEXT_REQ, new Jt809Ext.TextReq(42, 0, "请立即靠边停车"),
                Jt809Ext.CTRL_TEXT_ACK, new Jt809Ext.TextAck(42, 0),
                Jt809Ext.CTRL_TRAVEL_ACK, new Jt809Ext.TravelAck(0x02, new byte[]{1, 2, 3}),
                Jt809Ext.CTRL_EMERGENCY_REQ, new Jt809Ext.Emergency("AUTH123", "cmnet", "u", "p", "10.1.2.3", 7008, 0, T),
                Jt809Ext.CTRL_MONITOR_ACK, new Jt809Ext.Code(0));
        cases.forEach((sub, data) -> {
            Jt809Message back = roundTrip(new Jt809Message(Jt809Message.DOWN_CTRL_MSG, 7,
                    new VehicleMsg("粤B12345", 2, sub, data)), config);
            VehicleMsg m = Jt809Ext.complete(back.getBody());
            assertThat(m.getSubType()).isEqualTo(sub);
            assertThat(m.getPlate()).isEqualTo("粤B12345");
            if (data instanceof Jt809Ext.TravelAck t) {
                assertThat(m.<Jt809Ext.TravelAck>getData().data()).isEqualTo(t.data());
            } else {
                assertThat(m.<Object>getData()).isEqualTo(data);
            }
        });
    }

    @Test
    void exchangeSubBusinessesOnDownExgMsg() {
        Jt809Config config = new Jt809Config(10001, false, 0, 0, 0);
        // 0x9200 协议库不认识，整段留成字节；模块按车辆信封解出来
        Jt809Message back = roundTrip(new Jt809Message(Jt809Ext.DOWN_EXG_MSG, 1,
                new VehicleMsg("粤B12345", 2, Jt809Ext.EXG_RETURN_STARTUP, new Jt809Ext.Code(1))), config);
        assertThat(back.<Object>getBody()).isInstanceOf(byte[].class);
        VehicleMsg m = Jt809Ext.decodeVehicle(back.getBody());
        assertThat(m.getSubType()).isEqualTo(Jt809Ext.EXG_RETURN_STARTUP);
        assertThat(m.<Jt809Ext.Code>getData().code()).isEqualTo(1);

        Jt809Message req = roundTrip(new Jt809Message(Jt809Message.UP_EXG_MSG, 2,
                new ExgMsg("粤B12345", 2, Jt809Ext.EXG_APPLY_HISTORY, new Jt809Ext.TimeRange(T, T.plusSeconds(3600)))), config);
        assertThat(Jt809Ext.complete(req.getBody()).<Jt809Ext.TimeRange>getData())
                .isEqualTo(new Jt809Ext.TimeRange(T, T.plusSeconds(3600)));

        Jt809Message driver = roundTrip(new Jt809Message(Jt809Message.UP_EXG_MSG, 3, new ExgMsg("粤B12345", 2,
                Jt809Ext.EXG_REPORT_DRIVER_INFO_ACK, new Jt809Ext.DriverInfo("张三", "440300", "QC123", "深圳"))), config);
        assertThat(Jt809Ext.complete(driver.getBody()).<Jt809Ext.DriverInfo>getData().name()).isEqualTo("张三");

        // 没有数据体的子业务（0x920A）解出来是 null
        Jt809Message empty = roundTrip(new Jt809Message(Jt809Ext.DOWN_EXG_MSG, 4,
                new VehicleMsg("粤B12345", 2, Jt809Ext.EXG_REPORT_DRIVER_INFO, null)), config);
        assertThat(Jt809Ext.decodeVehicle(empty.getBody()).<Object>getData()).isNull();
    }

    @Test
    void linkNoticesAndWarnings() {
        Jt809Config config = new Jt809Config(10001, false, 0, 0, 0);
        Jt809Message notice = roundTrip(new Jt809Message(Jt809Ext.UP_DISCONNECT_INFORM, 1, new Jt809Ext.Code(0)), config);
        assertThat(notice.<byte[]>getBody()).containsExactly(0);
        Jt809Message logout = roundTrip(new Jt809Message(Jt809Ext.DOWN_DISCONNECT_REQ, 2,
                new LinkBodies.DownConnectReq(123456)), config);
        assertThat(logout.getMsgId()).isEqualTo(Jt809Ext.DOWN_DISCONNECT_REQ);

        var tips = new Jt809Ext.WarnTips(3, 0x0001, T, "前方路段事故多发");
        Jt809Message warn = roundTrip(new Jt809Message(Jt809Message.DOWN_WARN_MSG, 3,
                new VehicleMsg("粤B12345", 2, Jt809Ext.WARN_INFORM_TIPS, tips)), config);
        assertThat(Jt809Ext.complete(warn.getBody()).<Object>getData()).isEqualTo(tips);
    }

    @Test
    void gnssConversionUsesBusinessZoneAndIntegerUnits() {
        ZoneId shanghai = ZoneId.of("Asia/Shanghai");
        Position p = Position.builder().lng(114.057865).lat(22.543096).altitude(-5).speed(62.6).direction(370)
                .gpsTime(Instant.parse("2026-12-04T00:30:05Z")).statusFlags(3).alarmFlags(1).mileage(12345.6).build();
        ExgMsg.GnssData g = GnssConverter.toGnss(p, shanghai, Instant.now());
        assertThat(g.time).isEqualTo(LocalDateTime.of(2026, 12, 4, 8, 30, 5));
        assertThat(g.speed).isEqualTo(63);
        assertThat(g.recorderSpeed).isEqualTo(63);
        assertThat(g.mileageKm).isEqualTo(12346);
        assertThat(g.direction).isEqualTo(10);
        assertThat(g.altitude).isZero();
        Position back = GnssConverter.toPosition(g, shanghai);
        assertThat(back.gpsTime()).isEqualTo(Instant.parse("2026-12-04T00:30:05Z"));
        assertThat(back.lat()).isEqualTo(22.543096);
    }

    @Test
    void warnTypeMapping() {
        WarnTypes types = new WarnTypes(Map.of("PLATFORM_FATIGUE", 0, "CUSTOM_X", 0x0010));
        assertThat(types.map("TERMINAL_EMERGENCY")).hasValue(WarnTypes.EMERGENCY);
        assertThat(types.map("PLATFORM_OVERSPEED")).hasValue(WarnTypes.OVERSPEED);
        assertThat(types.map("TERMINAL_FATIGUE")).hasValue(WarnTypes.FATIGUE);
        assertThat(types.map("PLATFORM_FENCE_OUT")).hasValue(WarnTypes.EXIT_AREA);
        assertThat(types.map("PLATFORM_ROUTE_OFF")).hasValue(WarnTypes.DEVIATE);
        // 配置覆盖：0 表示不报
        assertThat(types.map("PLATFORM_FATIGUE")).isEmpty();
        assertThat(types.map("CUSTOM_X")).hasValue(0x0010);
        assertThat(types.map("ADAS_FCW")).isEmpty();
    }
}

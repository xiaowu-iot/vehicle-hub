package io.github.xiaowuiot.vehicle.ai.assist.diagnosis;

import io.github.xiaowuiot.protocol.jt808.Jt808Header;
import io.github.xiaowuiot.protocol.jt808.Jt808Message;
import io.github.xiaowuiot.protocol.jt808.Jt808Version;
import io.github.xiaowuiot.protocol.jt808.body.Auth;
import io.github.xiaowuiot.protocol.jt808.body.GeneralResponse;
import io.github.xiaowuiot.protocol.jt808.body.RegisterResponse;
import io.github.xiaowuiot.protocol.jt808.codec.Jt808MessageEncoder;
import io.github.xiaowuiot.vehicle.ai.assist.diagnosis.Diagnosis.Kind;
import io.github.xiaowuiot.vehicle.ai.assist.diagnosis.Diagnosis.Severity;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.device.DeviceSession;
import io.github.xiaowuiot.vehicle.core.device.Protocol;
import io.github.xiaowuiot.vehicle.core.device.RawMessageLog.Direction;
import io.github.xiaowuiot.vehicle.core.device.RawMessageLog.RawMessage;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.platform.track.TrackPoint;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 接入诊断规则。报文用协议库编码生成（再按 808 规则转义、加 7E），不手写十六进制。
 */
class DiagnosisRulesTest {

    private static final String TID = "13800138000";
    private static final Instant NOW = Instant.parse("2026-12-05T08:00:00Z");
    private static final DeviceRef REGISTERED = new DeviceRef(TID, 1L, 2L, "粤B12345", 2, null, 1L);

    /** 协议库编码 → 转义 → 加首尾 7E，得到线上的整帧十六进制。 */
    static String frame(int msgId, int serial, Object body) {
        Jt808Header h = Jt808Header.of(Jt808Version.V2013, TID, msgId, serial);
        ByteBuf buf = Unpooled.buffer();
        Jt808MessageEncoder.encode(new Jt808Message(h, body), buf);
        byte[] raw = ByteBufUtil.getBytes(buf);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x7E);
        for (byte b : raw) {
            if (b == 0x7E) {
                out.write(0x7D);
                out.write(0x02);
            } else if (b == 0x7D) {
                out.write(0x7D);
                out.write(0x01);
            } else {
                out.write(b);
            }
        }
        out.write(0x7E);
        return HexFormat.of().withUpperCase().formatHex(out.toByteArray());
    }

    private static RawMessage up(int msgId, Instant t, Object body) {
        return new RawMessage(t, Direction.UP, Protocol.JT808, msgId, frame(msgId, 1, body), null);
    }

    private static RawMessage down(int msgId, Instant t, Object body) {
        return new RawMessage(t, Direction.DOWN, Protocol.JT808, msgId, frame(msgId, 2, body), null);
    }

    private static AccessFacts facts(DeviceRef device, DeviceSession session, List<RawMessage> rawNewestFirst,
                                     AccessFacts.PendingFacts pending, List<TrackPoint> track, Position position) {
        return new AccessFacts(TID, device, device.registered() ? "ACTIVE" : null, session,
                position == null ? null : new AccessFacts.ShadowFacts(false, NOW.minusSeconds(600), NOW.minusSeconds(600),
                        position, NOW.minusSeconds(600)),
                rawNewestFirst, List.of(), pending, track, "AUTO", NOW);
    }

    @Test
    void peekReadsFramesBuiltByProtocolLibrary() {
        String hex = frame(Jt808Peek.PLATFORM_GENERAL_REPLY, 7, new GeneralResponse(5, Jt808Peek.TERMINAL_AUTH, 1));
        Jt808Peek.Frame f = Jt808Peek.parse(hex).orElseThrow();
        assertThat(f.messageId()).isEqualTo(0x8001);
        assertThat(f.phone()).endsWith(TID);
        assertThat(Jt808Peek.generalReply(f)).hasValueSatisfying(r -> {
            assertThat(r.replyMessageId()).isEqualTo(0x0102);
            assertThat(r.result()).isEqualTo(1);
        });
        assertThat(Jt808Peek.parse("zz")).isEmpty();
    }

    @Test
    void authRejectedByPlatform() {
        List<RawMessage> raw = List.of(
                down(Jt808Peek.PLATFORM_GENERAL_REPLY, NOW.minusSeconds(59), new GeneralResponse(1, Jt808Peek.TERMINAL_AUTH, 1)),
                up(Jt808Peek.TERMINAL_AUTH, NOW.minusSeconds(60), new Auth("WRONG-CODE")));
        Diagnosis d = DiagnosisRules.diagnose(facts(REGISTERED, null, raw, null, List.of(), null), Kind.AUTH, 160);
        assertThat(d.findings()).extracting(Diagnosis.Finding::code).contains("AUTH_REJECTED");
        assertThat(d.findings().getFirst().severity()).isEqualTo(Severity.ERROR);
        assertThat(d.conclusion()).contains("鉴权被平台拒绝");
    }

    @Test
    void registerRejectedAndRegisterLoop() {
        List<RawMessage> raw = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            raw.addFirst(up(Jt808Peek.TERMINAL_REGISTER, NOW.minusSeconds(100 - i * 10L), null));
        }
        raw.addFirst(down(Jt808Peek.REGISTER_REPLY, NOW.minusSeconds(50), new RegisterResponse(1, RegisterResponse.TERMINAL_NOT_FOUND, null)));
        Diagnosis d = DiagnosisRules.diagnose(facts(REGISTERED, null, raw, null, List.of(), null), Kind.AUTH, 160);
        assertThat(d.findings()).extracting(Diagnosis.Finding::code).contains("REGISTER_REJECTED", "REGISTER_LOOP");
    }

    @Test
    void neverSeenTerminalAndPendingRegistration() {
        Diagnosis d = DiagnosisRules.diagnose(facts(DeviceRef.unregistered(TID), null, List.of(),
                new AccessFacts.PendingFacts("PENDING", 4, NOW.minusSeconds(30)), List.of(), null), Kind.OFFLINE, 160);
        assertThat(d.findings()).extracting(Diagnosis.Finding::code).contains("UNREGISTERED_PENDING", "NO_TRAFFIC");
        assertThat(d.findings()).allSatisfy(f -> assertThat(f.severity()).isEqualTo(Severity.ERROR));
    }

    @Test
    void onlineTerminalIsReportedAsOnline() {
        DeviceSession session = new DeviceSession(TID, Protocol.JT808, "2013", "node-0", "10.0.0.8:5000",
                NOW.minusSeconds(3600), NOW.minusSeconds(5));
        Diagnosis d = DiagnosisRules.diagnose(facts(REGISTERED, session, List.of(), null, List.of(), null), Kind.OFFLINE, 160);
        assertThat(d.findings()).extracting(Diagnosis.Finding::code).containsExactly("ONLINE");
        assertThat(d.conclusion()).isEqualTo("终端当前在线");
    }

    @Test
    void driftPointsAreCounted() {
        List<TrackPoint> track = new ArrayList<>();
        Instant t0 = NOW.minus(Duration.ofMinutes(30));
        for (int i = 0; i < 20; i++) {
            // 正常行驶约 36 km/h；第 10 个点跳到几十公里外
            double lng = i == 10 ? 114.8 : 114.05 + i * 0.0001;
            track.add(new TrackPoint(2L, TID, t0.plusSeconds(i * 10L), t0.plusSeconds(i * 10L + 1), lng, 22.54, 0, 36, 90,
                    null, 0, 0b11, false));
        }
        Position p = Position.builder().lng(114.05).lat(22.54).statusFlags(0b11).satellites(3).gpsTime(NOW).build();
        Diagnosis d = DiagnosisRules.diagnose(facts(REGISTERED, null, List.of(), null, track, p), Kind.DRIFT, 160);
        assertThat(d.findings()).extracting(Diagnosis.Finding::code).contains("DRIFT_POINTS", "FEW_SATELLITES");
        assertThat(d.findings()).filteredOn(f -> f.code().equals("DRIFT_POINTS")).singleElement()
                .satisfies(f -> assertThat(f.title()).contains("1 个漂移点"));
    }
}

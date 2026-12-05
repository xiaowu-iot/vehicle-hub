package io.github.xiaowuiot.vehicle.access.command;

import io.github.xiaowuiot.protocol.jt1078.Jt1078Bodies;
import io.github.xiaowuiot.protocol.jt808.Jt808Version;
import io.github.xiaowuiot.protocol.jt808.MessageId;
import io.github.xiaowuiot.protocol.jt808.body.TerminalParams;
import io.github.xiaowuiot.vehicle.access.TestSupport;
import io.github.xiaowuiot.vehicle.access.jt808.LocationTranslator;
import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.AlarmRecording;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.AvParameters;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.Channel;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.ChannelList;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.ChannelVideo;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.ChannelVideoParameters;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.ImageAnalysis;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.SleepWakeup;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.StreamSettings;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.Structured;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.WakePeriod;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 终端参数：1078 结构化参数的字节布局、经协议库 0x8103 / 0x0104 往返后能原样解回、原始字节和 2019 版字符串参数。
 */
class TerminalParameterTest {

    private static final Instant AT = Instant.parse("2026-12-05T02:00:00Z");
    private static final HexFormat HEX = HexFormat.of().withUpperCase();
    private static final StreamSettings LIVE = new StreamSettings(0, 1, 25, 15, 512);
    private static final StreamSettings STORAGE = new StreamSettings(1, 6, 50, 25, 2048);

    private final Jt808CommandTranslator translator = new Jt808CommandTranslator();
    private final Jt808ReplyTranslator replies = new Jt808ReplyTranslator(new LocationTranslator(ZoneId.of("Asia/Shanghai")));

    @BeforeAll
    static void register() {
        TestSupport.registerExtensions();
        ParameterTypes.register();
    }

    static Stream<Structured> structuredValues() {
        return Stream.of(
                new AvParameters(LIVE, STORAGE, 0b111, true),
                new ChannelList(List.of(new Channel(1, 1, Channel.AUDIO_VIDEO, false),
                        new Channel(2, 2, Channel.VIDEO, true), new Channel(3, 33, Channel.AUDIO, false))),
                new ChannelList(List.of()),
                new ChannelVideoParameters(List.of(new ChannelVideo(1, LIVE, STORAGE, 0b11),
                        new ChannelVideo(2, STORAGE, LIVE, 0))),
                // 没有通道时只有 1 字节，协议库会解成数字
                new ChannelVideoParameters(List.of()),
                new AlarmRecording(20, 5, 1),
                // 固定 2 字节，协议库会解成 WORD
                new ImageAnalysis(45, 3),
                new SleepWakeup(0b011, 0b101, 0b0011111, List.of(new WakePeriod(true, "07:30", "09:00"),
                        WakePeriod.disabled(), new WakePeriod(true, "17:45", "23:59"), WakePeriod.disabled())));
    }

    @ParameterizedTest
    @MethodSource("structuredValues")
    void structuredValueSurvivesSetAndQueryRoundTrip(Structured value) {
        Map<Long, Object> decoded = queryResponseOf(encodedSet(Map.of(value.id(), value)));

        Object expected = value instanceof ChannelList l
                // 编码时按音视频、音频、视频排序，解出来也是这个顺序
                ? new ChannelList(l.channels().stream().sorted(Comparator.comparingInt(Channel::type)).toList())
                : value;
        assertThat(decoded).containsExactly(Map.entry(value.id(), expected));
    }

    @Test
    void avParametersLayoutFollowsStandard() {
        byte[] bytes = Jt1078ParameterCodec.encode(new AvParameters(LIVE, STORAGE, 0x0047, true));

        assertThat(HEX.formatHex(bytes)).isEqualTo(
                // 实时流：CBR、CIF、关键帧 25、15 帧、512 kbps
                "00" + "01" + "0019" + "0F" + "00000200"
                        // 存储流：VBR、1080P、关键帧 50、25 帧、2048 kbps
                        + "01" + "06" + "0032" + "19" + "00000800"
                        // OSD、启用音频输出
                        + "0047" + "01");
    }

    @Test
    void channelListCountsByTypeAndOrdersEntries() {
        byte[] bytes = Jt1078ParameterCodec.encode(new ChannelList(List.of(new Channel(5, 5, Channel.VIDEO, true),
                new Channel(1, 1, Channel.AUDIO_VIDEO, false), new Channel(9, 33, Channel.AUDIO, false))));

        assertThat(HEX.formatHex(bytes)).isEqualTo("010101" + "01010000" + "09210100" + "05050201");
    }

    @Test
    void sleepWakeupUsesBcdTimesAndPadsToFourPeriods() {
        byte[] bytes = Jt1078ParameterCodec.encode(new SleepWakeup(0b010, 0, 0b1000001,
                List.of(new WakePeriod(true, "07:30", "19:05"))));

        assertThat(HEX.formatHex(bytes)).isEqualTo("02" + "00" + "41" + "01" + "07301905" + "00000000".repeat(3));
    }

    @Test
    void malformedStructuredValueFallsBackToRawBytes() {
        // 0x0075 只有 3 字节：厂家不规范时退回原始字节，不影响其他参数
        assertThat(Jt808ReplyTranslator.parameter(Structured.AV_PARAMETERS, new byte[]{1, 2, 3}))
                .isEqualTo(new ParameterValue.Bytes("010203"));
        // BCD 不合法
        byte[] badTime = Jt1078ParameterCodec.encode(new SleepWakeup(0, 0, 0, List.of()));
        badTime[4] = (byte) 0xAA;
        assertThat(Jt808ReplyTranslator.parameter(Structured.SLEEP_WAKEUP, badTime))
                .isInstanceOf(ParameterValue.Bytes.class);
    }

    @Test
    void rawBytesAndScalarsAreWrittenAsIs() {
        Map<Long, Object> params = new LinkedHashMap<>();
        params.put(0xF001L, new ParameterValue.Bytes("0A 0b 0C"));
        params.put(0x0001L, 30);
        params.put(0x0083L, "粤B12345");

        Map<Long, Object> decoded = queryResponseOf(encodedSet(params));

        assertThat(decoded).containsEntry(0xF001L, new ParameterValue.Bytes("0A0B0C"))
                .containsEntry(0x0001L, 30L)
                .containsEntry(0x0083L, "粤B12345");
    }

    @Test
    void structureUnderWrongIdIsRejected() {
        var command = new DeviceCommand.SetParameters(Map.of(0x0076L, new ImageAnalysis(1, 1)));

        assertThatThrownBy(() -> translator.translate(command)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("0x0076");
    }

    @Test
    void secondaryServerParametersOf2019AreStrings() {
        // 4 个字符的 APN：不登记成字符串时会按 DWORD 解成数字
        Map<Long, Object> decoded = queryResponseOf(encodedSet(Map.of(0x0023L, "WAP1", 0x0026L, "10.0.0.1")));

        assertThat(decoded).containsEntry(0x0023L, "WAP1").containsEntry(0x0026L, "10.0.0.1");
    }

    @Test
    void avAttributesReplyIsMap() {
        var attrs = new Jt1078Bodies.AvAttributes(6, 1, 0, 1, 320, true, 98, 1, 4);
        CommandReply reply = replies.translate(TestSupport.TERMINAL, Jt1078Bodies.AV_ATTRIBUTES_QUERY,
                TestSupport.roundTrip(Jt1078Bodies.AV_ATTRIBUTES, attrs), AT);

        assertThat(reply.success()).isTrue();
        assertThat(reply.body()).isInstanceOfSatisfying(Map.class, m -> assertThat(m)
                .containsEntry("audioCodec", 6).containsEntry("audioOutput", true).containsEntry("videoCodec", 98)
                .containsEntry("maxVideoChannels", 4).containsEntry("audioFrameLength", 320));
    }

    /** SetParameters → 0x8103 消息体（翻译器的输出）。 */
    private TerminalParams encodedSet(Map<Long, Object> params) {
        return (TerminalParams) translator.translate(new DeviceCommand.SetParameters(params)).getFirst().body();
    }

    /** 终端把同样的参数放进 0x0104 应答：经协议库编解码后交给应答翻译。 */
    @SuppressWarnings("unchecked")
    private Map<Long, Object> queryResponseOf(TerminalParams set) {
        var response = TestSupport.roundTrip(Jt808Version.V2019, MessageId.QUERY_PARAMS_RESPONSE,
                new TerminalParams(9, set.getParams()));
        return (Map<Long, Object>) replies.translate(TestSupport.TERMINAL, MessageId.QUERY_PARAMS, response, AT).body();
    }
}

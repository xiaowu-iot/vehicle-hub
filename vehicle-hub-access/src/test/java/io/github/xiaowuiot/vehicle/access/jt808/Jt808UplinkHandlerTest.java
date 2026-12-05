package io.github.xiaowuiot.vehicle.access.jt808;

import io.github.xiaowuiot.protocol.adas.ActiveSafetyExtension;
import io.github.xiaowuiot.protocol.adas.AlarmMark;
import io.github.xiaowuiot.protocol.adas.BsdAlarm;
import io.github.xiaowuiot.protocol.adas.SafetyAlarm;
import io.github.xiaowuiot.protocol.codec.session.Session;
import io.github.xiaowuiot.protocol.gb19056.Gb19056;
import io.github.xiaowuiot.protocol.jt808.MessageId;
import io.github.xiaowuiot.protocol.jt808.body.DriverInfo;
import io.github.xiaowuiot.protocol.jt808.body.GeneralResponse;
import io.github.xiaowuiot.protocol.jt808.body.Location;
import io.github.xiaowuiot.protocol.jt808.body.LocationBatch;
import io.github.xiaowuiot.protocol.jt808.body.LocationQueryResponse;
import io.github.xiaowuiot.protocol.jt808.body.Multimedia;
import io.github.xiaowuiot.protocol.jt808.body.PassThrough;
import io.github.xiaowuiot.protocol.jt808.body.Recorder;
import io.github.xiaowuiot.protocol.jt808.body.UpgradeResult;
import io.github.xiaowuiot.protocol.jt808.server.Jt808CommandSender;
import io.github.xiaowuiot.vehicle.access.TestSupport;
import io.github.xiaowuiot.vehicle.access.TestSupport.CapturingBus;
import io.github.xiaowuiot.vehicle.access.session.DeviceResolver;
import io.github.xiaowuiot.vehicle.access.support.BlockingTasks;
import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.CommandReplied;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.DriverReported;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.LocationReported;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.MediaReceived;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.PassThroughReported;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.RecorderReported;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.SafetyAlarmReported;
import io.github.xiaowuiot.vehicle.core.storage.LocalFileStore;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class Jt808UplinkHandlerTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final Instant NOW = Instant.parse("2026-12-04T02:00:00Z");
    private static final LocalDateTime BEIJING = LocalDateTime.of(2026, 12, 4, 9, 30);

    @TempDir
    Path dir;

    private final CapturingBus bus = new CapturingBus();
    private final BlockingTasks blocking = new BlockingTasks("test-io", 4);
    private final Session session = new Session(TestSupport.TERMINAL, Jt808CommandSender.PROTOCOL, new EmbeddedChannel());
    private LocalFileStore fileStore;
    private Jt808UplinkHandler handler;

    @BeforeEach
    void setUp() throws Exception {
        TestSupport.registerExtensions();
        fileStore = new LocalFileStore(dir, ZONE);
        handler = new Jt808UplinkHandler(bus, new DeviceResolver(DeviceDirectory.NONE), new LocationTranslator(ZONE),
                fileStore, blocking, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @AfterEach
    void tearDown() {
        blocking.close();
    }

    private static Location location(double lat) {
        return new Location().setLatitude(lat).setLongitude(114.0).setSpeed(40).setTime(BEIJING);
    }

    @Test
    void locationReport() {
        assertThat(handler.onMessage(session, TestSupport.roundTrip(MessageId.LOCATION, location(22.5)))
                .toCompletableFuture()).isCompleted();

        LocationReported e = bus.of(LocationReported.class).getFirst();
        assertThat(e.device().terminalId()).isEqualTo(TestSupport.TERMINAL);
        assertThat(e.replay()).isFalse();
        assertThat(e.position().lat()).isEqualTo(22.5);
        assertThat(e.occurredAt()).isEqualTo(NOW);
    }

    @Test
    void locationWithSafetyAlarmPublishesBoth() {
        AlarmMark mark = new AlarmMark("T000001", BEIJING, 0, 1);
        BsdAlarm bsd = new BsdAlarm().base(7, SafetyAlarm.FLAG_START, BsdAlarm.LEFT_REAR, 0, 30, 22.5, 114.0, BEIJING, mark);
        handler.onMessage(session, TestSupport.roundTrip(MessageId.LOCATION,
                location(22.5).putExtra(ActiveSafetyExtension.EXTRA_BSD, bsd)));

        SafetyAlarmReported alarm = bus.of(SafetyAlarmReported.class).getFirst();
        assertThat(alarm.alarm().category()).isEqualTo(io.github.xiaowuiot.vehicle.core.model.SafetyAlarm.Category.BSD);
        assertThat(alarm.alarm().attachmentCount()).isEqualTo(1);
        assertThat(alarm.position().lat()).isEqualTo(22.5);
    }

    @Test
    void locationQueryResponseIsTrackedAndOtherRepliesAreIgnored() {
        // 协议库打开 notifyResponses 后，指令应答匹配完也交给监听器
        handler.onMessage(session, TestSupport.roundTrip(MessageId.LOCATION_QUERY_RESPONSE,
                new LocationQueryResponse(5, location(23.1))));
        handler.onMessage(session, TestSupport.roundTrip(MessageId.TERMINAL_GENERAL_RESPONSE,
                new GeneralResponse(6, MessageId.TEXT_MESSAGE, GeneralResponse.SUCCESS)));

        assertThat(bus.of(LocationReported.class)).singleElement().satisfies(e -> {
            assertThat(e.position().lat()).isEqualTo(23.1);
            assertThat(e.replay()).isFalse();
        });
        assertThat(bus.events).hasSize(1);
    }

    @Test
    void blindAreaBatchIsReplay() {
        handler.onMessage(session, TestSupport.roundTrip(MessageId.LOCATION_BATCH,
                new LocationBatch(LocationBatch.TYPE_BLIND_AREA, List.of(location(22.1), location(22.2)))));
        handler.onMessage(session, TestSupport.roundTrip(MessageId.LOCATION_BATCH,
                new LocationBatch(LocationBatch.TYPE_NORMAL, List.of(location(22.3)))));

        List<LocationReported> events = bus.of(LocationReported.class);
        assertThat(events).extracting(LocationReported::replay).containsExactly(true, true, false);
        assertThat(events).extracting(e -> e.position().lat()).containsExactly(22.1, 22.2, 22.3);
    }

    @Test
    void multimediaIsStoredBeforeAck() throws Exception {
        byte[] jpeg = "fake-jpeg-content".getBytes(StandardCharsets.US_ASCII);
        Multimedia.Data data = new Multimedia.Data(42, Multimedia.TYPE_IMAGE, Multimedia.FORMAT_JPEG, 0, 1,
                location(22.5), jpeg);

        handler.onMessage(session, TestSupport.roundTrip(MessageId.MULTIMEDIA_DATA, data))
                .toCompletableFuture().get(5, TimeUnit.SECONDS);

        MediaReceived e = bus.of(MediaReceived.class).getFirst();
        assertThat(e.mediaId()).isEqualTo(42);
        assertThat(e.channel()).isEqualTo(1);
        assertThat(e.fileKey()).startsWith("media/").endsWith(".jpg");
        assertThat(e.position().lat()).isEqualTo(22.5);
        try (InputStream in = fileStore.open(e.fileKey()).orElseThrow()) {
            assertThat(in.readAllBytes()).isEqualTo(jpeg);
        }
    }

    @Test
    void passThroughKeepsRawPayload() {
        handler.onMessage(session, TestSupport.roundTrip(MessageId.PASS_THROUGH_UP,
                new PassThrough(PassThrough.TYPE_SERIAL_1, new byte[]{0x01, (byte) 0xAB, 0x7E})));

        PassThroughReported e = bus.of(PassThroughReported.class).getFirst();
        assertThat(e.passThroughType()).isEqualTo(PassThrough.TYPE_SERIAL_1);
        assertThat(e.values()).isEmpty();
        assertThat(e.payloadHex()).isEqualTo("01AB7E");
    }

    @Test
    void driverIdentity() {
        DriverInfo info = new DriverInfo(DriverInfo.CARD_IN, BEIJING, DriverInfo.READ_OK, "张三",
                "440300199001011234", "深圳市交通运输局", LocalDate.of(2030, 1, 31), null);
        handler.onMessage(session, TestSupport.roundTrip(MessageId.DRIVER_INFO, info));

        DriverReported e = bus.of(DriverReported.class).getFirst();
        assertThat(e.driver().state()).isEqualTo(DriverInfo.CARD_IN);
        assertThat(e.driver().name()).isEqualTo("张三");
        assertThat(e.driver().certificateNo()).isEqualTo("440300199001011234");
        assertThat(e.driver().validUntil()).isEqualTo("20300131");
        assertThat(e.driver().time()).isEqualTo(Instant.parse("2026-12-04T01:30:00Z"));
    }

    @Test
    void recorderUploadParsedWithGb19056() {
        byte[] block = Recorder.sampleData(Gb19056.CMD_VEHICLE, BEIJING, 0, "粤B12345");
        byte[] packet = Gb19056.frame(true, Gb19056.CMD_VEHICLE, block);
        handler.onMessage(session, TestSupport.roundTrip(MessageId.RECORDER_UPLOAD,
                new Recorder.Upload(3, Gb19056.CMD_VEHICLE, packet)));

        RecorderReported e = bus.of(RecorderReported.class).getFirst();
        assertThat(e.command()).isEqualTo(Gb19056.CMD_VEHICLE);
        assertThat(e.data()).containsEntry("vin", "LSVAU2180N2123456").containsEntry("plate", "粤B12345");
    }

    @Test
    void brokenRecorderPacketKeepsRawData() {
        handler.onMessage(session, TestSupport.roundTrip(MessageId.RECORDER_UPLOAD,
                new Recorder.Upload(3, Gb19056.CMD_VEHICLE, new byte[]{0x55, 0x7A, 0x05})));

        RecorderReported e = bus.of(RecorderReported.class).getFirst();
        assertThat(e.data()).containsKeys("error", "raw");
    }

    @Test
    void upgradeResultIsPublishedAsReplyTo8108() {
        handler.onMessage(session, TestSupport.roundTrip(MessageId.UPGRADE_RESULT,
                new UpgradeResult(52, UpgradeResult.CANCELLED)));

        CommandReply reply = bus.of(CommandReplied.class).getFirst().reply();
        assertThat(reply.terminalId()).isEqualTo(TestSupport.TERMINAL);
        assertThat(reply.requestMessageId()).isEqualTo(MessageId.UPGRADE_PACKAGE);
        assertThat(reply.replyMessageId()).isEqualTo(MessageId.UPGRADE_RESULT);
        assertThat(reply.success()).isFalse();
        assertThat(reply.body()).isEqualTo(Map.of("upgradeType", 52, "result", UpgradeResult.CANCELLED));
        assertThat(Jt808UplinkHandler.upgradeReply(TestSupport.TERMINAL, new UpgradeResult(0, UpgradeResult.SUCCESS),
                NOW).success()).isTrue();
    }
}

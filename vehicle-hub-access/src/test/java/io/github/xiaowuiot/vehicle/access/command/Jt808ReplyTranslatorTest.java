package io.github.xiaowuiot.vehicle.access.command;

import io.github.xiaowuiot.protocol.jt1078.Jt1078Bodies;
import io.github.xiaowuiot.protocol.jt808.Jt808Message;
import io.github.xiaowuiot.protocol.jt808.Jt808Version;
import io.github.xiaowuiot.protocol.jt808.MessageId;
import io.github.xiaowuiot.protocol.jt808.body.GeneralResponse;
import io.github.xiaowuiot.protocol.jt808.body.Location;
import io.github.xiaowuiot.protocol.jt808.body.LocationQueryResponse;
import io.github.xiaowuiot.protocol.jt808.body.Multimedia;
import io.github.xiaowuiot.protocol.jt808.body.TerminalAttributes;
import io.github.xiaowuiot.protocol.jt808.body.TerminalParams;
import io.github.xiaowuiot.vehicle.access.TestSupport;
import io.github.xiaowuiot.vehicle.access.jt808.LocationTranslator;
import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.command.CommandReply.Status;
import io.github.xiaowuiot.vehicle.core.model.Position;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class Jt808ReplyTranslatorTest {

    private static final Instant AT = Instant.parse("2026-12-04T02:00:00Z");

    private final Jt808ReplyTranslator translator = new Jt808ReplyTranslator(new LocationTranslator(ZoneId.of("Asia/Shanghai")));

    @BeforeAll
    static void register() {
        TestSupport.registerExtensions();
    }

    @ParameterizedTest
    @CsvSource({"0,SUCCESS", "1,FAILURE", "2,BAD_MESSAGE", "3,UNSUPPORTED", "4,ALARM_CONFIRMED"})
    void generalResponseByResultCode(int result, Status expected) {
        CommandReply reply = translator.translate(TestSupport.TERMINAL, MessageId.TEXT_MESSAGE,
                TestSupport.roundTrip(MessageId.TERMINAL_GENERAL_RESPONSE,
                        new GeneralResponse(7, MessageId.TEXT_MESSAGE, result)), AT);

        assertThat(reply.status()).isEqualTo(expected);
        assertThat(reply.requestMessageId()).isEqualTo(MessageId.TEXT_MESSAGE);
        assertThat(reply.replyMessageId()).isEqualTo(MessageId.TERMINAL_GENERAL_RESPONSE);
        assertThat(reply.body()).isNull();
    }

    @Test
    void locationQueryResponseIsPosition() {
        Location l = new Location().setLatitude(22.5).setLongitude(114.0).setSpeed(30)
                .setTime(LocalDateTime.of(2026, 12, 4, 10, 0));
        CommandReply reply = translator.translate(TestSupport.TERMINAL, MessageId.LOCATION_QUERY,
                TestSupport.roundTrip(MessageId.LOCATION_QUERY_RESPONSE, new LocationQueryResponse(3, l)), AT);

        assertThat(reply.success()).isTrue();
        assertThat(reply.body()).isInstanceOfSatisfying(Position.class, p -> {
            assertThat(p.lat()).isEqualTo(22.5);
            assertThat(p.gpsTime()).isEqualTo(Instant.parse("2026-12-04T02:00:00Z"));
        });
    }

    @Test
    void locationQueryResponseWithoutLocationIsStillASuccessfulReply() {
        var message = new Jt808Message(TestSupport.header(Jt808Version.V2013, MessageId.LOCATION_QUERY_RESPONSE),
                new LocationQueryResponse(3, null));

        CommandReply reply = translator.translate(TestSupport.TERMINAL, MessageId.LOCATION_QUERY, message, AT);

        assertThat(reply.success()).isTrue();
        assertThat(reply.body()).isNull();
    }

    @Test
    void parametersAreMapById() {
        Map<Long, Object> params = new LinkedHashMap<>();
        params.put(TerminalParams.HEARTBEAT_INTERVAL, 60L);
        params.put(TerminalParams.MAIN_SERVER_ADDRESS, "jt.example.com");
        CommandReply reply = translator.translate(TestSupport.TERMINAL, MessageId.QUERY_PARAMS,
                TestSupport.roundTrip(MessageId.QUERY_PARAMS_RESPONSE, new TerminalParams(5, params)), AT);

        assertThat(reply.body()).isEqualTo(Map.of(TerminalParams.HEARTBEAT_INTERVAL, 60L,
                TerminalParams.MAIN_SERVER_ADDRESS, "jt.example.com"));
    }

    @Test
    void attributesAreMap() {
        TerminalAttributes attrs = new TerminalAttributes().setTerminalType(0b100).setMakerId("MAKER")
                .setModel("M100").setTerminalId("T000001").setIccid("89860000000000000001")
                .setHardwareVersion("H1").setFirmwareVersion("F2").setGnssAttr(3).setCommAttr(32);
        CommandReply reply = translator.translate(TestSupport.TERMINAL, MessageId.QUERY_ATTRIBUTES,
                TestSupport.roundTrip(MessageId.ATTRIBUTES_RESPONSE, attrs), AT);

        assertThat(reply.body()).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
                .containsEntry("model", "M100")
                .containsEntry("firmwareVersion", "F2")
                .containsEntry("iccid", "89860000000000000001")
                .containsEntry("gnssAttributes", 3);
    }

    @Test
    void resourceListIsListOfMaps() {
        Jt1078Bodies.ResourceList list = new Jt1078Bodies.ResourceList(9, List.of(new Jt1078Bodies.Resource(1,
                LocalDateTime.of(2026, 12, 4, 8, 0), LocalDateTime.of(2026, 12, 4, 8, 5), 0, 0, 0, 1, 1024)));
        CommandReply reply = translator.translate(TestSupport.TERMINAL, Jt1078Bodies.RESOURCE_QUERY,
                TestSupport.roundTrip(Jt1078Bodies.RESOURCE_LIST, list), AT);

        assertThat(reply.body()).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.LIST)
                .singleElement().isEqualTo(Map.of("channel", 1, "startTime", "261204080000",
                        "endTime", "261204080500", "alarmFlags", 0L, "mediaType", 0, "streamType", 0,
                        "storageType", 1, "size", 1024L));
    }

    @Test
    void cameraResponseCarriesMediaIds() {
        CommandReply ok = translator.translate(TestSupport.TERMINAL, MessageId.CAMERA_COMMAND,
                TestSupport.roundTrip(MessageId.CAMERA_RESPONSE, new Multimedia.CameraResponse(1, 0, List.of(11L, 12L))), AT);
        CommandReply unsupported = translator.translate(TestSupport.TERMINAL, MessageId.CAMERA_COMMAND,
                TestSupport.roundTrip(MessageId.CAMERA_RESPONSE,
                        new Multimedia.CameraResponse(2, Multimedia.CameraResponse.CHANNEL_UNSUPPORTED, List.of())), AT);

        assertThat(ok.status()).isEqualTo(Status.SUCCESS);
        assertThat(ok.body()).isEqualTo(Map.of("mediaIds", List.of(11L, 12L)));
        assertThat(unsupported.status()).isEqualTo(Status.UNSUPPORTED);
    }
}

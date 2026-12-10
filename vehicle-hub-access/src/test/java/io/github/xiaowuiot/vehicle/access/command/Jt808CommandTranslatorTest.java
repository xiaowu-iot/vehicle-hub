package io.github.xiaowuiot.vehicle.access.command;

import io.github.xiaowuiot.protocol.adas.ActiveSafetyExtension;
import io.github.xiaowuiot.protocol.adas.AlarmMark;
import io.github.xiaowuiot.protocol.adas.AttachmentBodies;
import io.github.xiaowuiot.protocol.gb19056.Gb19056;
import io.github.xiaowuiot.protocol.jt1078.Jt1078Bodies;
import io.github.xiaowuiot.protocol.jt808.Jt808Version;
import io.github.xiaowuiot.protocol.jt808.MessageId;
import io.github.xiaowuiot.protocol.jt808.body.CircleArea;
import io.github.xiaowuiot.protocol.jt808.body.InfoBodies;
import io.github.xiaowuiot.protocol.jt808.body.Jt808Body;
import io.github.xiaowuiot.protocol.jt808.body.Multimedia;
import io.github.xiaowuiot.protocol.jt808.body.PhoneBodies;
import io.github.xiaowuiot.protocol.jt808.body.PolygonArea;
import io.github.xiaowuiot.protocol.jt808.body.Recorder;
import io.github.xiaowuiot.protocol.jt808.body.RectangleArea;
import io.github.xiaowuiot.protocol.jt808.body.Route;
import io.github.xiaowuiot.protocol.jt808.body.SimpleBodies;
import io.github.xiaowuiot.protocol.jt808.body.TerminalControl;
import io.github.xiaowuiot.protocol.jt808.body.TerminalParams;
import io.github.xiaowuiot.protocol.jt808.body.TextMessage;
import io.github.xiaowuiot.protocol.jt808.body.UpgradePackage;
import io.github.xiaowuiot.vehicle.access.TestSupport;
import io.github.xiaowuiot.vehicle.access.adas.AlarmKeys;
import io.github.xiaowuiot.vehicle.core.command.Area;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.geo.GeoPoint;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Named.named;

/**
 * 每种 {@link DeviceCommand} 一个用例：翻译出的消息 ID 正确；消息体用协议库编码后再用协议库的解码器解回来（和终端看到的一致），
 * 字段与指令一致。
 */
class Jt808CommandTranslatorTest {

    private static final LocalDateTime T1 = LocalDateTime.of(2026, 12, 4, 8, 0);
    private static final LocalDateTime T2 = LocalDateTime.of(2026, 12, 4, 9, 30);
    private static final String ALARM_KEY = AlarmKeys.encode(new AlarmMark("T000001", T1, 0, 2));

    private final Jt808CommandTranslator translator = new Jt808CommandTranslator();

    @BeforeAll
    static void register() {
        TestSupport.registerExtensions();
    }

    /** 用例：指令、期望的消息 ID、对解码后消息体的断言。 */
    static Stream<Arguments> commands() {
        return Stream.of(
                cmd(new DeviceCommand.QueryLocation(), MessageId.LOCATION_QUERY, body -> assertThat(body).isNull()),
                cmd(new DeviceCommand.TrackLocation(10, 3600), MessageId.TRACKING_CONTROL,
                        (SimpleBodies.TrackingControl b) -> {
                            assertThat(b.getIntervalSeconds()).isEqualTo(10);
                            assertThat(b.getValidSeconds()).isEqualTo(3600);
                        }),
                cmd(DeviceCommand.SendText.ttsAndDisplay("前方路口减速"), MessageId.TEXT_MESSAGE, (TextMessage b) -> {
                    assertThat(b.getText()).isEqualTo("前方路口减速");
                    assertThat(b.getFlag()).isEqualTo(DeviceCommand.SendText.DISPLAY | DeviceCommand.SendText.TTS);
                }),
                cmd(new DeviceCommand.QueryParameters(List.of(0x0001L, 0x0029L)), MessageId.QUERY_PARAMS_BY_ID,
                        (SimpleBodies.QueryParamsById b) -> assertThat(b.getIds()).containsExactly(0x0001L, 0x0029L)),
                cmd(new DeviceCommand.SetParameters(Map.of(0x0001L, 30, 0x0083L, "粤B12345")), MessageId.SET_PARAMS,
                        (TerminalParams b) -> assertThat(b.getParams()).containsEntry(0x0001L, 30L)
                                .containsEntry(0x0083L, "粤B12345")),
                cmd(new DeviceCommand.QueryAttributes(), MessageId.QUERY_ATTRIBUTES, body -> assertThat(body).isNull()),
                cmd(new DeviceCommand.QueryAvAttributes(), Jt1078Bodies.AV_ATTRIBUTES_QUERY, body -> assertThat(body).isNull()),
                cmd(new DeviceCommand.ControlTerminal(4, null), MessageId.TERMINAL_CONTROL,
                        (TerminalControl b) -> assertThat(b.getCommand()).isEqualTo(TerminalControl.RESET)),
                cmd(new DeviceCommand.ControlVehicle(true), MessageId.VEHICLE_CONTROL,
                        (InfoBodies.VehicleControl b) -> assertThat(b.isLock()).isTrue()),
                cmd(new DeviceCommand.CallBack(true, "13900000000"), MessageId.CALL_BACK, (PhoneBodies.CallBack b) -> {
                    assertThat(b.getFlag()).isEqualTo(PhoneBodies.CallBack.LISTEN);
                    assertThat(b.getPhone()).isEqualTo("13900000000");
                }),
                cmd(new DeviceCommand.ConfirmAlarm(12, 1L), MessageId.ALARM_CONFIRM, (SimpleBodies.AlarmConfirm b) -> {
                    assertThat(b.getAlarmSerialNo()).isEqualTo(12);
                    assertThat(b.getTypes()).isEqualTo(1L);
                }),
                cmd(new DeviceCommand.TakePhoto(2, 3, 5, false, 1, 4), MessageId.CAMERA_COMMAND,
                        (Multimedia.CameraCommand b) -> {
                            assertThat(b.getChannel()).isEqualTo(2);
                            assertThat(b.getCommand()).isEqualTo(3);
                            assertThat(b.getInterval()).isEqualTo(5);
                            assertThat(b.isSave()).isFalse();
                        }),
                cmd(new DeviceCommand.CollectRecorder(Gb19056.CMD_MILEAGE, null), MessageId.RECORDER_COMMAND,
                        (Recorder.Command b) -> {
                            assertThat(b.cmd).isEqualTo(Gb19056.CMD_MILEAGE);
                            // 数据块是完整的 19056 下行包：AA 75 起始
                            Gb19056.Packet p = Gb19056.parse(b.block);
                            assertThat(p.isUp()).isFalse();
                            assertThat(p.getCmd()).isEqualTo(Gb19056.CMD_MILEAGE);
                        }),
                cmd(new DeviceCommand.Upgrade(0, "MAKER", "V2.0.1", new byte[3000]), MessageId.UPGRADE_PACKAGE,
                        (UpgradePackage b) -> {
                            assertThat(b.getVersion()).isEqualTo("V2.0.1");
                            assertThat(b.getData()).hasSize(3000);
                        }),
                cmd(new DeviceCommand.SetAreas(Area.Kind.CIRCLE, 1, List.of(new Area(9, 0,
                                List.of(GeoPoint.of(114.05, 22.54)), 500, 60, "261204080000", "261204093000", null))),
                        MessageId.SET_CIRCLE_AREA, (CircleArea b) -> {
                            CircleArea.Item item = b.getItems().getFirst();
                            assertThat(b.getSetType()).isEqualTo(1);
                            assertThat(item.id).isEqualTo(9);
                            assertThat(item.radiusMeters).isEqualTo(500);
                            assertThat(item.maxSpeed).isEqualTo(60);
                            assertThat(item.start).isEqualTo(T1);
                            assertThat(item.end).isEqualTo(T2);
                            assertThat(item.attr & CircleArea.ATTR_BY_TIME).isNotZero();
                            assertThat(item.attr & CircleArea.ATTR_SPEED_LIMIT).isNotZero();
                        }),
                cmd(new DeviceCommand.DeleteAreas(Area.Kind.ROUTE, List.of(3L, 4L)), MessageId.DELETE_ROUTE,
                        (CircleArea.Delete b) -> assertThat(b.getIds()).containsExactly(3L, 4L)),
                cmd(new DeviceCommand.StartLive("10.0.0.8", 7810, 0, 1, 0, 1), Jt1078Bodies.REALTIME_REQUEST,
                        (Jt1078Bodies.RealtimeRequest b) -> {
                            assertThat(b.host).isEqualTo("10.0.0.8");
                            assertThat(b.tcpPort).isEqualTo(7810);
                            assertThat(b.channel).isEqualTo(1);
                            assertThat(b.streamType).isEqualTo(Jt1078Bodies.STREAM_SUB);
                        }),
                cmd(new DeviceCommand.ControlLive(1, 0, 0, 0), Jt1078Bodies.REALTIME_CONTROL,
                        (Jt1078Bodies.RealtimeControl b) -> {
                            assertThat(b.channel).isEqualTo(1);
                            assertThat(b.command).isEqualTo(Jt1078Bodies.RealtimeControl.CLOSE);
                        }),
                cmd(new DeviceCommand.QueryRecordings(1, "261204080000", "000000000000", 0, 0, 0, 0),
                        Jt1078Bodies.RESOURCE_QUERY, (Jt1078Bodies.ResourceQuery b) -> {
                            assertThat(b.start).isEqualTo(T1);
                            assertThat(b.end).isNull();
                        }),
                cmd(new DeviceCommand.StartPlayback("10.0.0.8", 7810, 0, 2, 0, 0, 0, 0, 0, "261204080000",
                        "261204093000"), Jt1078Bodies.PLAYBACK_REQUEST, (Jt1078Bodies.PlaybackRequest b) -> {
                    assertThat(b.channel).isEqualTo(2);
                    assertThat(b.start).isEqualTo(T1);
                    assertThat(b.end).isEqualTo(T2);
                }),
                cmd(new DeviceCommand.ControlPlayback(2, 5, 0, "261204093000"), Jt1078Bodies.PLAYBACK_CONTROL,
                        (Jt1078Bodies.PlaybackControl b) -> {
                            assertThat(b.command).isEqualTo(Jt1078Bodies.PlaybackControl.SEEK);
                            assertThat(b.position).isEqualTo(T2);
                        }),
                cmd(new DeviceCommand.UploadAttachments("10.0.0.8", 7809, 0, ALARM_KEY, "0123456789abcdef0123456789abcdef"),
                        ActiveSafetyExtension.UPLOAD_COMMAND, (AttachmentBodies.UploadCommand b) -> {
                            assertThat(b.host).isEqualTo("10.0.0.8");
                            assertThat(b.tcpPort).isEqualTo(7809);
                            assertThat(b.alarmNo).isEqualTo("0123456789abcdef0123456789abcdef");
                            assertThat(AlarmKeys.encode(b.mark)).isEqualTo(ALARM_KEY);
                        }),
                // 云台指令协议库里没有消息体类，翻译成字节数组
                cmd(new DeviceCommand.ControlPtz(5, DeviceCommand.PtzAction.UP, 100), 0x9301,
                        (byte[] b) -> assertThat(b).containsExactly(5, 1, 100)),
                cmd(new DeviceCommand.Raw(MessageId.TEXT_MESSAGE, new TextMessage(TextMessage.FLAG_TTS, "原样下发"), null),
                        MessageId.TEXT_MESSAGE, (TextMessage b) -> assertThat(b.getText()).isEqualTo("原样下发"))
        );
    }

    static Stream<Arguments> ptzActions() {
        return Stream.of(
                Arguments.of(DeviceCommand.PtzAction.STOP, 0x9301, new byte[]{6, 0, 0}),
                Arguments.of(DeviceCommand.PtzAction.UP, 0x9301, new byte[]{6, 1, (byte) 200}),
                Arguments.of(DeviceCommand.PtzAction.DOWN, 0x9301, new byte[]{6, 2, (byte) 200}),
                Arguments.of(DeviceCommand.PtzAction.LEFT, 0x9301, new byte[]{6, 3, (byte) 200}),
                Arguments.of(DeviceCommand.PtzAction.RIGHT, 0x9301, new byte[]{6, 4, (byte) 200}),
                Arguments.of(DeviceCommand.PtzAction.FOCUS_FAR, 0x9302, new byte[]{6, 0}),
                Arguments.of(DeviceCommand.PtzAction.FOCUS_NEAR, 0x9302, new byte[]{6, 1}),
                Arguments.of(DeviceCommand.PtzAction.IRIS_OPEN, 0x9303, new byte[]{6, 0}),
                Arguments.of(DeviceCommand.PtzAction.IRIS_CLOSE, 0x9303, new byte[]{6, 1}),
                Arguments.of(DeviceCommand.PtzAction.WIPER_ON, 0x9304, new byte[]{6, 1}),
                Arguments.of(DeviceCommand.PtzAction.WIPER_OFF, 0x9304, new byte[]{6, 0}),
                Arguments.of(DeviceCommand.PtzAction.INFRARED_ON, 0x9305, new byte[]{6, 1}),
                Arguments.of(DeviceCommand.PtzAction.INFRARED_OFF, 0x9305, new byte[]{6, 0}),
                Arguments.of(DeviceCommand.PtzAction.ZOOM_IN, 0x9306, new byte[]{6, 0}),
                Arguments.of(DeviceCommand.PtzAction.ZOOM_OUT, 0x9306, new byte[]{6, 1}));
    }

    @ParameterizedTest(name = "{0} → 0x{1}")
    @MethodSource("ptzActions")
    void ptzActionsMapTo9301To9306(DeviceCommand.PtzAction action, int messageId, byte[] body) {
        assertThat(translator.translate(new DeviceCommand.ControlPtz(6, action, 200))).singleElement()
                .satisfies(r -> {
                    assertThat(r.messageId()).isEqualTo(messageId);
                    assertThat((byte[]) r.body()).containsExactly(body);
                });
    }

    @Test
    void everyPtzActionIsCovered() {
        assertThat(ptzActions().map(a -> a.get()[0]).collect(Collectors.toSet()))
                .containsExactlyInAnyOrder((Object[]) DeviceCommand.PtzAction.values());
    }

    @SuppressWarnings("unchecked")
    private static <T> Arguments cmd(DeviceCommand command, int messageId, Consumer<T> check) {
        return Arguments.of(named(command.displayName() + " " + command.getClass().getSimpleName(), command), messageId,
                (Consumer<Object>) check);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("commands")
    void translatesEveryCommand(DeviceCommand command, int messageId, Consumer<Object> check) {
        List<Jt808Request> requests = translator.translate(command);

        assertThat(requests).singleElement().satisfies(r -> {
            assertThat(r.messageId()).isEqualTo(messageId);
            Object body = r.body() == null || r.body() instanceof byte[] ? r.body()
                    : TestSupport.roundTrip(Jt808Version.V2019, messageId, (Jt808Body) r.body()).getBody();
            check.accept(body);
        });
    }

    @Test
    void everyPermittedCommandHasACase() {
        Set<Class<?>> covered = commands().map(a -> ((org.junit.jupiter.api.Named<?>) a.get()[0]).getPayload().getClass())
                .collect(Collectors.toSet());
        assertThat(covered).containsAll(Arrays.asList(DeviceCommand.class.getPermittedSubclasses()));
    }

    @Test
    void queryAllParametersUses8104() {
        assertThat(translator.translate(new DeviceCommand.QueryParameters(List.of())))
                .containsExactly(new Jt808Request(MessageId.QUERY_PARAMS, null));
    }

    @Test
    void rectangleUsesLeftTopAndRightBottom() {
        Area area = new Area(1, 0, List.of(GeoPoint.of(114.0, 22.6), GeoPoint.of(114.1, 22.5)), 0, 0, null, null, null);
        RectangleArea body = (RectangleArea) translator.translate(
                new DeviceCommand.SetAreas(Area.Kind.RECTANGLE, 0, List.of(area))).getFirst().body();
        RectangleArea.Item item = ((RectangleArea) TestSupport.roundTrip(MessageId.SET_RECTANGLE_AREA, body).getBody())
                .getItems().getFirst();
        assertThat(item.topLat).isEqualTo(22.6);
        assertThat(item.leftLng).isEqualTo(114.0);
        assertThat(item.bottomLat).isEqualTo(22.5);
        assertThat(item.rightLng).isEqualTo(114.1);
    }

    @Test
    void polygonsAndRoutesAreOneMessageEach() {
        List<GeoPoint> triangle = List.of(GeoPoint.of(114.0, 22.5), GeoPoint.of(114.1, 22.5), GeoPoint.of(114.05, 22.6));
        List<Jt808Request> polygons = translator.translate(new DeviceCommand.SetAreas(Area.Kind.POLYGON, 0, List.of(
                new Area(1, 0, triangle, 0, 0, null, null, null), new Area(2, 0, triangle, 0, 80, null, null, null))));
        assertThat(polygons).extracting(Jt808Request::messageId).containsExactly(MessageId.SET_POLYGON_AREA,
                MessageId.SET_POLYGON_AREA);
        PolygonArea second = TestSupport.roundTrip(MessageId.SET_POLYGON_AREA, (Jt808Body) polygons.get(1).body()).getBody();
        assertThat(second.id()).isEqualTo(2);
        assertThat(second.maxSpeed()).isEqualTo(80);
        assertThat(second.getPoints()).hasSize(3);

        List<Jt808Request> routes = translator.translate(new DeviceCommand.SetAreas(Area.Kind.ROUTE, 0, List.of(
                new Area(5, 0, triangle, 30, 60, null, null, null))));
        Route route = TestSupport.roundTrip(MessageId.SET_ROUTE, (Jt808Body) routes.getFirst().body()).getBody();
        assertThat(route.getPoints()).hasSize(3).allSatisfy(p -> {
            assertThat(p.width).isEqualTo(30);
            assertThat(p.hasSpeedLimit()).isTrue();
            assertThat(p.maxSpeed).isEqualTo(60);
        });
    }

    @Test
    void doorControlValuesAreReversedBetween2013And2019() {
        Jt808Body lock = (Jt808Body) translator.translate(new DeviceCommand.ControlVehicle(true)).getFirst().body();
        Jt808Body unlock = (Jt808Body) translator.translate(new DeviceCommand.ControlVehicle(false)).getFirst().body();

        // 2013：控制标志 BYTE，bit0 = 1 加锁
        byte[] lock2013 = TestSupport.encode(Jt808Version.V2013, MessageId.VEHICLE_CONTROL, lock);
        byte[] unlock2013 = TestSupport.encode(Jt808Version.V2013, MessageId.VEHICLE_CONTROL, unlock);
        assertThat(lock2013).hasSize(1);
        assertThat(lock2013[0]).isEqualTo((byte) 1);
        assertThat(unlock2013[0]).isEqualTo((byte) 0);

        // 2019：控制类型数量 WORD | 类型 ID 0x0001 车门 | 参数 BYTE，0 = 车门锁闭、1 = 开启，与 2013 相反
        byte[] lock2019 = TestSupport.encode(Jt808Version.V2019, MessageId.VEHICLE_CONTROL, lock);
        byte[] unlock2019 = TestSupport.encode(Jt808Version.V2019, MessageId.VEHICLE_CONTROL, unlock);
        assertThat(lock2019).hasSize(5);
        assertThat(lock2019[4]).isEqualTo((byte) 0);
        assertThat(unlock2019[4]).isEqualTo((byte) 1);

        // 两个版本解出来的语义一致
        for (Jt808Version v : List.of(Jt808Version.V2013, Jt808Version.V2019)) {
            InfoBodies.VehicleControl decoded = TestSupport.roundTrip(v, MessageId.VEHICLE_CONTROL, lock).getBody();
            assertThat(decoded.isLock()).as("%s 版加锁", v).isTrue();
        }
    }

    @Test
    void invalidCommandsAreRejected() {
        Area twoPointCircle = new Area(1, 0, List.of(GeoPoint.of(114, 22), GeoPoint.of(114, 23)), 100, 0, null, null, null);
        assertThatThrownBy(() -> translator.translate(new DeviceCommand.SetAreas(Area.Kind.CIRCLE, 0, List.of(twoPointCircle))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("点数");
        assertThatThrownBy(() -> translator.translate(new DeviceCommand.QueryRecordings(1, "2026-12-04", null, 0, 0, 0, 0)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("yyMMddHHmmss");
        assertThatThrownBy(() -> translator.translate(new DeviceCommand.UploadAttachments("h", 1, 0, "ABCD", "no")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> translator.translate(new DeviceCommand.Raw(0x8F00, "不是消息体", null)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

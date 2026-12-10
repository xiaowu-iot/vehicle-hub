package io.github.xiaowuiot.vehicle.access.command;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;

import io.github.xiaowuiot.protocol.adas.ActiveSafetyExtension;
import io.github.xiaowuiot.protocol.adas.AttachmentBodies;
import io.github.xiaowuiot.protocol.gb19056.Gb19056;
import io.github.xiaowuiot.protocol.jt1078.Jt1078Bodies;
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
import io.github.xiaowuiot.vehicle.access.adas.AlarmKeys;
import io.github.xiaowuiot.vehicle.core.command.Area;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand.CallBack;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand.CollectRecorder;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand.ConfirmAlarm;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand.ControlLive;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand.ControlPlayback;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand.ControlPtz;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand.ControlTerminal;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand.ControlVehicle;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand.DeleteAreas;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand.QueryAttributes;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand.QueryAvAttributes;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand.QueryLocation;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand.QueryParameters;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand.QueryRecordings;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand.Raw;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand.SendText;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand.SetAreas;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand.SetParameters;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand.StartLive;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand.StartPlayback;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand.TakePhoto;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand.TrackLocation;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand.Upgrade;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand.UploadAttachments;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue;
import io.github.xiaowuiot.vehicle.core.geo.GeoPoint;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.IntStream;

/**
 * 与协议无关的 {@link DeviceCommand} → 808（含 1078、主动安全扩展）的下行消息。
 * <p>
 * 对 sealed 接口做穷举 switch，不写 default：core 新增指令时这里编译不过，不会漏翻译。
 * 大多数指令翻译成一条消息；多边形、路线在 808 里一条消息只能带一个区域，会翻译成多条，由网关依次下发。
 * <p>
 * 版本差异（文本类型、车门控制取值、制造商 ID 长度……）不在这里处理：协议库的消息体编码时按终端会话里的消息头版本组包，
 * 同一个消息体对象发给 2013 和 2019 的终端会编出不同的字节。
 */
public class Jt808CommandTranslator {

    /** 区域限速时超速持续多少秒才报警（core 的区域定义里没有这一项，取常用值）。 */
    static final int OVERSPEED_SECONDS = 10;

    /** 路线没有给宽度时的路段宽度（米）。 */
    static final int DEFAULT_ROUTE_WIDTH = 50;

    /** 0x8801 的亮度、对比度、饱和度、色度，core 的拍照指令里没有，用终端常见默认值。 */
    private static final int[] DEFAULT_PICTURE = {128, 64, 64, 128};

    private static final DateTimeFormatter TERMINAL_TIME = DateTimeFormatter.ofPattern("yyMMddHHmmss");

    /**
     * @throws IllegalArgumentException 指令参数不合法（区域点数不对、时间格式不对、参数值类型不支持……）
     */
    public List<Jt808Request> translate(DeviceCommand command) {
        return switch (command) {
            case QueryLocation q -> one(MessageId.LOCATION_QUERY, null);
            case TrackLocation t -> one(MessageId.TRACKING_CONTROL,
                    new SimpleBodies.TrackingControl(t.intervalSeconds(), t.validSeconds()));
            case SendText t -> one(MessageId.TEXT_MESSAGE, new TextMessage(t.flags(), t.type(), t.text()));
            case QueryParameters q -> q.ids().isEmpty() ? one(MessageId.QUERY_PARAMS, null)
                    : one(MessageId.QUERY_PARAMS_BY_ID, new SimpleBodies.QueryParamsById(q.ids()));
            case SetParameters s -> one(MessageId.SET_PARAMS, new TerminalParams(parameters(s.parameters())));
            case QueryAttributes q -> one(MessageId.QUERY_ATTRIBUTES, null);
            case ControlTerminal t -> one(MessageId.TERMINAL_CONTROL,
                    new TerminalControl(t.command(), blankToNull(t.arguments())));
            // 2013 版「1 加锁」、2019 版「0 加锁」，由消息体按会话版本编码
            case ControlVehicle v -> one(MessageId.VEHICLE_CONTROL, new InfoBodies.VehicleControl(v.lockDoor()));
            case CallBack c -> one(MessageId.CALL_BACK, new PhoneBodies.CallBack(
                    c.monitor() ? PhoneBodies.CallBack.LISTEN : PhoneBodies.CallBack.NORMAL, c.phone()));
            case ConfirmAlarm a -> one(MessageId.ALARM_CONFIRM,
                    new SimpleBodies.AlarmConfirm(a.alarmSerialNo(), a.alarmTypes()));
            case TakePhoto p -> one(MessageId.CAMERA_COMMAND, new Multimedia.CameraCommand(p.channel(), p.count(),
                    p.interval(), p.save() ? 1 : 0, p.resolution(), p.quality(), DEFAULT_PICTURE.clone()));
            // 808 只是信封，数据块是完整的 GB/T 19056 下行数据包
            case CollectRecorder r -> one(MessageId.RECORDER_COMMAND,
                    new Recorder.Command(r.command(), Gb19056.frame(false, r.command(), r.payload())));
            case Upgrade u -> one(MessageId.UPGRADE_PACKAGE,
                    new UpgradePackage(u.type(), u.makerId(), u.version(), u.firmware()));
            case SetAreas s -> setAreas(s);
            case DeleteAreas d -> one(deleteMessageId(d.kind()), new CircleArea.Delete(d.areaIds()));
            // 0x1003 应答没有流水号，协议库按应答类型匹配（Jt1078Extension 里登记过）
            case QueryAvAttributes q -> one(Jt1078Bodies.AV_ATTRIBUTES_QUERY, null);
            case StartLive l -> one(Jt1078Bodies.REALTIME_REQUEST, new Jt1078Bodies.RealtimeRequest(l.host(),
                    l.tcpPort(), l.udpPort(), l.channel(), l.dataType(), l.streamType()));
            case ControlLive l -> one(Jt1078Bodies.REALTIME_CONTROL,
                    new Jt1078Bodies.RealtimeControl(l.channel(), l.command(), l.closeType(), l.streamType()));
            case QueryRecordings r -> one(Jt1078Bodies.RESOURCE_QUERY, new Jt1078Bodies.ResourceQuery(r.channel(),
                    time(r.startTime()), time(r.endTime()), r.alarmFlags(), r.mediaType(), r.streamType(),
                    r.storageType()));
            case StartPlayback p -> one(Jt1078Bodies.PLAYBACK_REQUEST, new Jt1078Bodies.PlaybackRequest(p.host(),
                    p.tcpPort(), p.udpPort(), p.channel(), p.mediaType(), p.streamType(), p.storageType(), p.playMode(),
                    p.speed(), time(p.startTime()), time(p.endTime())));
            case ControlPlayback p -> one(Jt1078Bodies.PLAYBACK_CONTROL,
                    new Jt1078Bodies.PlaybackControl(p.channel(), p.command(), p.speed(), time(p.seekTime())));
            case ControlPtz p -> ptz(p);
            case UploadAttachments u -> one(ActiveSafetyExtension.UPLOAD_COMMAND, new AttachmentBodies.UploadCommand(
                    u.host(), u.tcpPort(), u.udpPort(), AlarmKeys.decode(u.alarmKey()), u.alarmNo()));
            case Raw r -> one(r.messageId(), rawBody(r.body()));
        };
    }

    private static List<Jt808Request> one(int messageId, Object body) {
        return List.of(new Jt808Request(messageId, body));
    }

    private static Map<Long, Object> parameters(Map<Long, Object> parameters) {
        Map<Long, Object> sorted = new TreeMap<>();
        parameters.forEach((id, value) -> sorted.put(id, switch (value) {
            case String s -> s;
            case Number n -> n;
            case byte[] bytes -> bytes.clone();
            case Boolean b -> b ? 1L : 0L;
            case ParameterValue.Bytes b -> b.toBytes();
            case ParameterValue.Structured s when s.id() == id -> Jt1078ParameterCodec.encode(s);
            case ParameterValue.Structured s -> throw new IllegalArgumentException(
                    Messages.get("access.param.structMismatch", "0x%04X".formatted(id), "0x%04X".formatted(s.id())));
            default -> throw new IllegalArgumentException(Messages.get("access.param.unsupportedType",
                    "0x%04X".formatted(id), value.getClass().getSimpleName()));
        }));
        return sorted;
    }

    // ---------------- 1078 云台 ----------------

    static final int PTZ_ROTATE = 0x9301;
    static final int PTZ_FOCUS = 0x9302;
    static final int PTZ_IRIS = 0x9303;
    static final int PTZ_WIPER = 0x9304;
    static final int PTZ_INFRARED = 0x9305;
    static final int PTZ_ZOOM = 0x9306;

    /**
     * 云台指令的消息体都很短，协议库里没有对应的消息体类，直接组字节：
     * <ul>
     *   <li>0x9301：通道号、方向（0 停止 1 上 2 下 3 左 4 右）、速度 0~255</li>
     *   <li>0x9302 焦距 / 0x9303 光圈 / 0x9306 变倍：通道号、0 调大 1 调小</li>
     *   <li>0x9304 雨刷 / 0x9305 红外补光：通道号、0 停止 1 启动</li>
     * </ul>
     */
    static List<Jt808Request> ptz(ControlPtz p) {
        int ch = p.channel();
        return switch (p.action()) {
            case STOP -> one(PTZ_ROTATE, bytes(ch, 0, 0));
            case UP -> one(PTZ_ROTATE, bytes(ch, 1, p.speed()));
            case DOWN -> one(PTZ_ROTATE, bytes(ch, 2, p.speed()));
            case LEFT -> one(PTZ_ROTATE, bytes(ch, 3, p.speed()));
            case RIGHT -> one(PTZ_ROTATE, bytes(ch, 4, p.speed()));
            case FOCUS_FAR -> one(PTZ_FOCUS, bytes(ch, 0));
            case FOCUS_NEAR -> one(PTZ_FOCUS, bytes(ch, 1));
            case IRIS_OPEN -> one(PTZ_IRIS, bytes(ch, 0));
            case IRIS_CLOSE -> one(PTZ_IRIS, bytes(ch, 1));
            case WIPER_ON -> one(PTZ_WIPER, bytes(ch, 1));
            case WIPER_OFF -> one(PTZ_WIPER, bytes(ch, 0));
            case INFRARED_ON -> one(PTZ_INFRARED, bytes(ch, 1));
            case INFRARED_OFF -> one(PTZ_INFRARED, bytes(ch, 0));
            case ZOOM_IN -> one(PTZ_ZOOM, bytes(ch, 0));
            case ZOOM_OUT -> one(PTZ_ZOOM, bytes(ch, 1));
        };
    }

    private static byte[] bytes(int... values) {
        byte[] out = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            if (values[i] < 0 || values[i] > 255) {
                throw new IllegalArgumentException(Messages.get("access.command.byteRange", values[i]));
            }
            out[i] = (byte) values[i];
        }
        return out;
    }

    private static Object rawBody(Object body) {
        return switch (body) {
            case null -> null;
            case Jt808Body b -> b;
            case byte[] bytes -> bytes.clone();
            default -> throw new IllegalArgumentException(Messages.get("access.command.rawBody", body.getClass().getName()));
        };
    }

    // ---------------- 区域 ----------------

    private static List<Jt808Request> setAreas(SetAreas s) {
        if (s.areas().isEmpty()) {
            throw new IllegalArgumentException(Messages.get("access.area.empty"));
        }
        return switch (s.kind()) {
            case CIRCLE -> one(MessageId.SET_CIRCLE_AREA,
                    new CircleArea(s.action(), s.areas().stream().map(Jt808CommandTranslator::circle).toList()));
            case RECTANGLE -> one(MessageId.SET_RECTANGLE_AREA,
                    new RectangleArea(s.action(), s.areas().stream().map(Jt808CommandTranslator::rectangle).toList()));
            case POLYGON -> s.areas().stream()
                    .map(a -> new Jt808Request(MessageId.SET_POLYGON_AREA, polygon(a))).toList();
            case ROUTE -> s.areas().stream()
                    .map(a -> new Jt808Request(MessageId.SET_ROUTE, route(a))).toList();
        };
    }

    private static int deleteMessageId(Area.Kind kind) {
        return switch (kind) {
            case CIRCLE -> MessageId.DELETE_CIRCLE_AREA;
            case RECTANGLE -> MessageId.DELETE_RECTANGLE_AREA;
            case POLYGON -> MessageId.DELETE_POLYGON_AREA;
            case ROUTE -> MessageId.DELETE_ROUTE;
        };
    }

    private static CircleArea.Item circle(Area a) {
        requirePoints(a, 1, 1);
        GeoPoint c = a.points().getFirst();
        return new CircleArea.Item(a.id(), attributes(a), c.lat(), c.lng(), a.radius(), time(a.startTime()),
                time(a.endTime()), a.maxSpeed(), OVERSPEED_SECONDS);
    }

    private static RectangleArea.Item rectangle(Area a) {
        requirePoints(a, 2, 2);
        GeoPoint leftTop = a.points().getFirst();
        GeoPoint rightBottom = a.points().getLast();
        return new RectangleArea.Item(a.id(), attributes(a), leftTop.lat(), leftTop.lng(), rightBottom.lat(),
                rightBottom.lng(), limits(a));
    }

    private static PolygonArea polygon(Area a) {
        requirePoints(a, 3, Integer.MAX_VALUE);
        return new PolygonArea(a.id(), attributes(a), limits(a),
                a.points().stream().map(p -> new PolygonArea.Point(p.lat(), p.lng())).toList());
    }

    /**
     * 路线：points 是拐点，相邻两个拐点之间是一个路段。路段宽度用 radius（没有给时取默认值），
     * 限速放在每个路段上（808 的路线限速是按路段的）。
     */
    private static Route route(Area a) {
        requirePoints(a, 2, Integer.MAX_VALUE);
        int width = a.radius() > 0 ? Math.min(a.radius(), 255) : DEFAULT_ROUTE_WIDTH;
        int segmentAttr = a.maxSpeed() > 0 ? Route.SEG_SPEED_LIMIT : 0;
        List<GeoPoint> points = a.points();
        List<Route.Point> turns = IntStream.range(0, points.size())
                .mapToObj(i -> new Route.Point(i + 1, i + 1, points.get(i).lat(), points.get(i).lng(), width,
                        segmentAttr, 0, 0, a.maxSpeed(), OVERSPEED_SECONDS))
                .toList();
        LocalDateTime start = time(a.startTime());
        LocalDateTime end = time(a.endTime());
        int attr = a.attributes() & ~Route.ATTR_BY_TIME | (start != null && end != null ? Route.ATTR_BY_TIME : 0);
        return new Route(a.id(), attr, start, end, turns);
    }

    /** 时间段、限速两个属性位跟着实际有没有值走，避免属性位和后面的字段对不上导致终端解析错位。 */
    private static int attributes(Area a) {
        boolean byTime = time(a.startTime()) != null && time(a.endTime()) != null;
        int attr = a.attributes() & ~(CircleArea.ATTR_BY_TIME | CircleArea.ATTR_SPEED_LIMIT);
        return attr | (byTime ? CircleArea.ATTR_BY_TIME : 0) | (a.maxSpeed() > 0 ? CircleArea.ATTR_SPEED_LIMIT : 0);
    }

    private static io.github.xiaowuiot.protocol.jt808.body.Area.Limits limits(Area a) {
        return new io.github.xiaowuiot.protocol.jt808.body.Area.Limits(time(a.startTime()), time(a.endTime()),
                a.maxSpeed(), a.maxSpeed() > 0 ? OVERSPEED_SECONDS : 0);
    }

    private static void requirePoints(Area a, int min, int max) {
        int n = a.points().size();
        if (n < min || n > max) {
            throw new IllegalArgumentException(min == max
                    ? Messages.get("access.area.pointsExact", String.valueOf(a.id()), n, min)
                    : Messages.get("access.area.pointsAtLeast", String.valueOf(a.id()), n, min));
        }
    }

    // ---------------- 工具 ----------------

    /** 终端时间 yyMMddHHmmss（北京时间），空或全 0 表示不限。 */
    static LocalDateTime time(String value) {
        if (value == null || value.isBlank() || value.chars().allMatch(c -> c == '0')) {
            return null;
        }
        try {
            return LocalDateTime.parse(value.trim(), TERMINAL_TIME);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(Messages.get("access.command.timeFormat", value), e);
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}

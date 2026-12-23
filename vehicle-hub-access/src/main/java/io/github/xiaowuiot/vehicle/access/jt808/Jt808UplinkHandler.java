package io.github.xiaowuiot.vehicle.access.jt808;

import io.github.xiaowuiot.protocol.codec.session.Session;
import io.github.xiaowuiot.protocol.codec.util.RateLimitedLog;
import io.github.xiaowuiot.protocol.jt1078.Jt1078Bodies;
import io.github.xiaowuiot.protocol.jt808.Jt808Message;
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
import io.github.xiaowuiot.protocol.jt808.server.Jt808MessageListener;
import io.github.xiaowuiot.vehicle.access.command.LateReplies;
import io.github.xiaowuiot.vehicle.access.command.ResourceListWaits;
import io.github.xiaowuiot.vehicle.access.session.DeviceResolver;
import io.github.xiaowuiot.vehicle.access.support.BlockingTasks;
import io.github.xiaowuiot.vehicle.access.support.Values;
import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.CommandReplied;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.DriverReported;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.LocationReported;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.MediaReceived;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.PassThroughReported;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.RecorderReported;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.SafetyAlarmReported;
import io.github.xiaowuiot.vehicle.core.model.DriverIdentity;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.core.model.SafetyAlarm;
import io.github.xiaowuiot.vehicle.core.storage.FileStore;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * 808 上行业务消息 → 总线事件。
 * <p>
 * 在 Netty IO 线程里调用，约定：
 * <ul>
 *   <li>能同步完成的（位置、透传、驾驶员……）只做内存转换和 {@link EventBus#publish}（不阻塞），立即返回成功，协议库随即回应答；</li>
 *   <li>要落盘的（多媒体）交给 {@link BlockingTasks}，存好了 future 才完成——协议库在 future 成功后才回 0x8800，
 *       存储失败就不回，终端会重传，数据不丢；</li>
 *   <li>转换出错（厂家字段不规范）只记日志并照常应答：重传同样的数据也解析不了，不能让终端一直重发。</li>
 * </ul>
 * <p>
 * 终端对指令的应答（0x0001、0x0104、0x0201……）也会交到这里（协议库的 notifyResponses），返回值被忽略、不回应答；
 * 目前只取 0x0201 里的位置，其余应答由指令网关处理；0x0001 另外看一眼是不是指令超时后才到的（{@link LateReplies}）。
 * <p>
 * 0x0108 升级结果通知不是协议库意义上的应答（没有流水号、不对应等待中的指令），以 {@link CommandReplied} 发布。
 * <p>
 * 没列出的消息（事件报告、提问应答、CAN 数据……）不产生事件，协议库按是否认识该消息回成功或不支持。
 */
@Slf4j
public class Jt808UplinkHandler implements Jt808MessageListener {

    private static final CompletableFuture<Void> DONE = CompletableFuture.completedFuture(null);
    private static final RateLimitedLog FAILURE_LOG = new RateLimitedLog(LoggerFactory.getLogger(Jt808UplinkHandler.class), 1000);
    private static final DateTimeFormatter YMD = DateTimeFormatter.BASIC_ISO_DATE;

    private final EventBus bus;
    private final DeviceResolver resolver;
    private final LocationTranslator translator;
    private final FileStore fileStore;
    private final BlockingTasks blockingTasks;
    private final Clock clock;
    private final LateReplies lateReplies;
    private final ResourceListWaits resourceLists;

    public Jt808UplinkHandler(EventBus bus, DeviceResolver resolver, LocationTranslator translator, FileStore fileStore,
                              BlockingTasks blockingTasks, Clock clock) {
        this(bus, resolver, translator, fileStore, blockingTasks, clock, new LateReplies(clock),
                new ResourceListWaits());
    }

    /**
     * @param lateReplies   和指令网关共用：网关记下超时的指令，这里收到晚到的应答时打日志
     * @param resourceLists 和指令网关共用：网关等录像列表，这里收到后交过去
     */
    public Jt808UplinkHandler(EventBus bus, DeviceResolver resolver, LocationTranslator translator, FileStore fileStore,
                              BlockingTasks blockingTasks, Clock clock, LateReplies lateReplies,
                              ResourceListWaits resourceLists) {
        this.bus = bus;
        this.resolver = resolver;
        this.translator = translator;
        this.fileStore = fileStore;
        this.blockingTasks = blockingTasks;
        this.clock = clock;
        this.lateReplies = lateReplies;
        this.resourceLists = resourceLists;
    }

    @Override
    public CompletionStage<Void> onMessage(Session session, Jt808Message message) {
        Instant now = clock.instant();
        DeviceRef device = resolver.jt808(session.getDeviceId());
        Object body = message.getBody();
        try {
            return switch (body) {
                case Location l -> {
                    publishLocation(device, l, false, now);
                    yield DONE;
                }
                // 0x0201 位置查询应答：协议库先用它完成等待中的指令（notifyResponses），再交到这里，位置照样进轨迹
                case LocationQueryResponse q when q.getLocation() != null -> {
                    publishLocation(device, q.getLocation(), false, now);
                    yield DONE;
                }
                case LocationBatch b -> {
                    // 类型 1 是盲区补报：只入轨迹，不参与实时报警
                    for (Location l : b.getLocations()) {
                        publishLocation(device, l, b.isBlindArea(), now);
                    }
                    yield DONE;
                }
                case Multimedia.Data d -> storeMedia(device, d, now);
                case PassThrough p -> {
                    // 透传内容由平台按传感器模板解析，接入层只搬运原始数据
                    bus.publish(new PassThroughReported(device, p.getType(), Map.of(), Values.hex(p.getContent()), now));
                    yield DONE;
                }
                case DriverInfo d -> {
                    bus.publish(new DriverReported(device, toDriver(d, now), now));
                    yield DONE;
                }
                case Recorder.Upload r -> {
                    bus.publish(new RecorderReported(device, r.cmd, RecorderData.parse(r.block), now));
                    yield DONE;
                }
                // 通用应答：等着的指令已经由协议库完成；指令超时后才到的，交给 LateReplies 打日志
                case GeneralResponse g -> {
                    lateReplies.onGeneralReply(session.getDeviceId(), g.getReplyMsgId(), g.getResult());
                    yield DONE;
                }
                // 录像列表：终端先回过通用应答的，网关还在等这一条；超时后才到的打日志
                case Jt1078Bodies.ResourceList r -> {
                    resourceLists.onList(session.getDeviceId(), r.getReplySerialNo(), message);
                    lateReplies.onReply(session.getDeviceId(), Jt1078Bodies.RESOURCE_QUERY,
                            "录像列表 " + r.getItems().size() + " 段");
                    yield DONE;
                }
                case UpgradeResult u -> {
                    bus.publish(new CommandReplied(device, upgradeReply(device.terminalId(), u, now), now));
                    yield DONE;
                }
                case null, default -> DONE;
            };
        } catch (RuntimeException e) {
            FAILURE_LOG.warn("上行消息转换失败，已应答但未产生事件", session + " " + message.getHeader(), e);
            return DONE;
        }
    }

    /**
     * 0x0108 升级结果通知是终端对 0x8108 升级包的最终结果（0x8108 的通用应答只表示收到了升级包），
     * 按指令应答发布：请求消息 0x8108、应答消息 0x0108，内容为升级类型和结果码（0 成功 1 失败 2 取消）。
     */
    static CommandReply upgradeReply(String terminalId, UpgradeResult u, Instant now) {
        CommandReply.Status status = u.getResult() == UpgradeResult.SUCCESS ? CommandReply.Status.SUCCESS
                : CommandReply.Status.FAILURE;
        return new CommandReply(terminalId, MessageId.UPGRADE_PACKAGE, MessageId.UPGRADE_RESULT, status,
                Map.of("upgradeType", u.getType(), "result", u.getResult()), now);
    }

    /** 位置（含 0x0201 查询应答里的位置）及其中的主动安全报警。 */
    void publishLocation(DeviceRef device, Location l, boolean replay, Instant now) {
        Position position = translator.toPosition(l, now);
        bus.publish(new LocationReported(device, position, replay, now));
        for (SafetyAlarm alarm : translator.safetyAlarms(l, now)) {
            bus.publish(new SafetyAlarmReported(device, alarm, position, now));
        }
    }

    private CompletionStage<Void> storeMedia(DeviceRef device, Multimedia.Data d, Instant now) {
        Position position = d.getLocation() == null ? null : translator.toPosition(d.getLocation(), now);
        String fileName = "media-%d.%s".formatted(d.getMediaId(), extension(d.getFormat()));
        return blockingTasks.submit(() -> fileStore.put("media", fileName, d.getData()))
                .thenAccept(key -> bus.publish(new MediaReceived(device, d.getMediaId(), d.getType(), d.getFormat(),
                        d.getEvent(), d.getChannel(), key, position, now)));
    }

    /** 多媒体格式编码：0 JPEG 1 TIF 2 MP3 3 WAV 4 WMV。 */
    static String extension(int format) {
        return switch (format) {
            case 0 -> "jpg";
            case 1 -> "tif";
            case 2 -> "mp3";
            case 3 -> "wav";
            case 4 -> "wmv";
            default -> "bin";
        };
    }

    private DriverIdentity toDriver(DriverInfo d, Instant now) {
        return new DriverIdentity(d.getStatus(), translator.toInstant(d.getTime(), now), d.getReadResult(), d.getName(),
                d.getCertNo(), d.getAuthority(), d.getValidUntil() == null ? null : d.getValidUntil().format(YMD),
                d.getIdCard());
    }
}

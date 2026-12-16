package io.github.xiaowuiot.vehicle.integration.jt809.upper;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.xiaowuiot.protocol.jt809.Jt809Message;
import io.github.xiaowuiot.protocol.jt809.body.ExgMsg;
import io.github.xiaowuiot.protocol.jt809.body.PlatformMsg;
import io.github.xiaowuiot.protocol.jt809.body.VehicleBodies;
import io.github.xiaowuiot.protocol.jt809.body.VehicleMsg;
import io.github.xiaowuiot.vehicle.core.config.ProtocolZone;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.storage.FileStore;
import io.github.xiaowuiot.vehicle.integration.IntegrationError;
import io.github.xiaowuiot.vehicle.integration.IntegrationProperties;
import io.github.xiaowuiot.vehicle.integration.jt809.GnssConverter;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809Configs;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809Event;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809EventKind;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809EventStore;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809Subordinate;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809SubordinateRepository;
import io.github.xiaowuiot.vehicle.integration.jt809.codec.Jt809Ext;
import io.github.xiaowuiot.vehicle.integration.support.ConfigChanged;
import io.github.xiaowuiot.vehicle.integration.support.IntegrationTasks;
import io.github.xiaowuiot.vehicle.integration.support.NettyResources;
import io.github.xiaowuiot.vehicle.integration.support.OutboundGuard;
import io.github.xiaowuiot.vehicle.integration.support.SecretCipher;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 809 上级平台角色：接收下级平台接入，把下级报的定位并进平台（发 {@code LocationReported} 到总线，
 * 平台照常存轨迹、判报警、推送），对下级发查岗、督办、拍照。默认关闭（{@code vh.integration.jt809.upper.enabled}）。
 * <p>
 * 下级报的车按车牌找平台档案；找不到的用 {@code DeviceRef.unregistered("809:接入码:车牌")}，
 * 和本平台自己接入的终端区分开，也不会和别的下级的同名车牌混在一起。
 */
@Slf4j
@Component
@ConditionalOnHubRole(HubRole.INTEGRATION)
@ConditionalOnProperty(prefix = "vh.integration.jt809.upper", name = "enabled", havingValue = "true")
public class Jt809UpperService implements SmartLifecycle, UpperServer.Callbacks {

    private final Jt809SubordinateRepository repository;
    private final Jt809EventStore events;
    private final DeviceDirectory directory;
    private final EventBus bus;
    private final FileStore files;
    private final SecretCipher cipher;
    private final IntegrationTasks tasks;
    private final IntegrationProperties.Jt809 props;
    private final ZoneId zone;
    private final Clock clock;
    private final NettyResources netty;
    private final OutboundGuard outbound;
    private volatile UpperServer server;

    /** 接入码 → 启用的下级平台。IO 线程里查，只能走内存。 */
    private volatile Map<Long, UpperServer.Subordinate> subordinates = Map.of();
    /** 车牌 → 档案，下级每个定位都要查，缓存一分钟。 */
    private final Cache<String, Optional<DeviceRef>> plates = Caffeine.newBuilder().maximumSize(100_000)
            .expireAfterWrite(Duration.ofMinutes(1)).build();
    private final AtomicLong infoIds = new AtomicLong(System.currentTimeMillis() / 1000 % 1_000_000);
    private final AtomicLong supervisionIds = new AtomicLong(System.currentTimeMillis() / 1000 % 1_000_000);
    private volatile boolean running;

    public Jt809UpperService(Jt809SubordinateRepository repository, Jt809EventStore events, DeviceDirectory directory,
                             EventBus bus, FileStore files, SecretCipher cipher, NettyResources netty,
                             IntegrationTasks tasks, IntegrationProperties props, ProtocolZone protocolZone, Clock clock,
                             OutboundGuard outbound) {
        this.repository = repository;
        this.events = events;
        this.directory = directory;
        this.bus = bus;
        this.files = files;
        this.cipher = cipher;
        this.tasks = tasks;
        this.props = props.getJt809();
        this.zone = protocolZone.zone();
        this.clock = clock;
        this.netty = netty;
        this.outbound = outbound;
    }

    // ======================= 生命周期 =======================

    @Override
    public void start() {
        reload();
        var upper = props.getUpper();
        server = new UpperServer(upper.getPort(), upper.getBindAddress(), netty.group(), this, clock,
                upper.getLinkTestInterval(), upper.getIdleTimeout(), outbound,
                proxyProtocol(upper.getProxyProtocol()));
        try {
            server.start();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        running = true;
    }

    @Override
    public void stop() {
        running = false;
        if (server != null) {
            server.stop();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return DEFAULT_PHASE - 100;
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void onConfigChanged(ConfigChanged event) {
        if (event.area() == ConfigChanged.Area.JT809_SUBORDINATE) {
            Map<Long, UpperServer.Subordinate> before = subordinates;
            reload();
            // 停用或改了配置的下级：断开，让它按新配置重新登录
            before.forEach((code, old) -> {
                UpperServer.Subordinate now = subordinates.get(code);
                if ((now == null || now.configVersion() != old.configVersion()) && server != null) {
                    server.kick(code);
                }
            });
        }
    }

    public void reload() {
        Map<Long, UpperServer.Subordinate> map = new HashMap<>();
        for (Jt809Subordinate s : repository.findByEnabledTrue()) {
            try {
                var keys = Jt809Configs.CryptoKeys.parse(cipher.decrypt(s.getCryptoKeys()));
                List<String> whitelist = s.getIpWhitelist() == null || s.getIpWhitelist().isBlank() ? List.of()
                        : Arrays.stream(s.getIpWhitelist().split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList();
                map.put(s.getAccessCode(), new UpperServer.Subordinate(s.getId(), s.getName(), s.getAccessCode(),
                        s.getUserId(), cipher.decrypt(s.getPassword()),
                        Jt809Configs.config(s.getAccessCode(), s.getStandard(), s.getProtocolVersion(), s.isEncrypt(), keys),
                        whitelist, s.getDownLinkHost(), s.getVersion() == null ? 0 : s.getVersion()));
            } catch (RuntimeException e) {
                log.error("下级平台 {} 配置无效，已跳过", s.getName(), e);
            }
        }
        subordinates = Map.copyOf(map);
    }

    // ======================= 下级上报 =======================

    @Override
    public UpperServer.Subordinate find(long accessCode) {
        return subordinates.get(accessCode);
    }

    @Override
    public void onLocation(UpperServer.Subordinate sub, String plate, int color, ExgMsg.GnssData gnss, boolean history) {
        DeviceRef device = plates.get(sub.accessCode() + "|" + plate + "|" + color,
                        k -> directory.findByPlate(plate, color))
                .orElseGet(() -> DeviceRef.unregistered("809:" + sub.accessCode() + ":" + plate));
        try {
            // 补报（0x1203）的点按盲区补传处理：只入轨迹，不触发实时报警
            bus.publish(new HubEvent.LocationReported(device, GnssConverter.toPosition(gnss, zone), history, clock.instant()));
        } catch (IllegalArgumentException e) {
            log.debug("下级 {} 车辆 {} 的定位不合法：{}", sub.name(), plate, e.getMessage());
        }
    }

    @Override
    public void onMessage(UpperServer.Subordinate sub, Jt809Message message) {
        tasks.run("809 处理下级 " + sub.name() + " 的消息", () -> handle(sub, message));
    }

    @Override
    public void onSession(UpperServer.Subordinate sub, boolean online) {
        tasks.run("记录下级上下线", () -> record(sub, Jt809EventKind.LINK_NOTICE, 0, null, null, null,
                Messages.get(online ? "jt809.upper.subLogin" : "jt809.upper.subMainDown"), null, Jt809Event.Status.INFO, null));
    }

    private void handle(UpperServer.Subordinate sub, Jt809Message msg) {
        Object body = msg.getBody();
        switch (body) {
            case PlatformMsg p -> onPlatformMsg(sub, p);
            case VehicleMsg v -> onVehicleMsg(sub, Jt809Ext.complete(v));
            case null, default -> {
                int code = body instanceof byte[] b && b.length > 0 ? b[0] & 0xFF : -1;
                String text = switch (msg.getMsgId()) {
                    case Jt809Ext.UP_DISCONNECT_INFORM -> Messages.get("jt809.upper.subDown").formatted(code);
                    case Jt809Ext.UP_CLOSELINK_INFORM -> Messages.get("jt809.upper.subClose").formatted(code);
                    default -> Messages.get("jt809.upper.received").formatted(msg.getMsgId());
                };
                record(sub, msg.getMsgId() == Jt809Ext.UP_DISCONNECT_INFORM || msg.getMsgId() == Jt809Ext.UP_CLOSELINK_INFORM
                        ? Jt809EventKind.LINK_NOTICE : Jt809EventKind.OTHER, msg.getMsgId(), null, null, null, text,
                        null, Jt809Event.Status.INFO, null);
            }
        }
    }

    private void onPlatformMsg(UpperServer.Subordinate sub, PlatformMsg p) {
        switch (p.getSubType()) {
            case PlatformMsg.POST_QUERY_ACK -> {
                PlatformMsg.PostQuery a = p.getData();
                events.findRef(Jt809Event.Role.UPPER, sub.id(), Jt809EventKind.POST_QUERY, a.infoId).ifPresentOrElse(
                        e -> events.finish(e.getId(), Jt809Event.Status.ANSWERED, a.content, sub.name(), null),
                        () -> record(sub, Jt809EventKind.POST_QUERY, p.getSubType(), null, null, a.infoId,
                                Messages.get("jt809.upper.unknownPostAnswer", a.content), null, Jt809Event.Status.INFO, null));
            }
            case PlatformMsg.INFO_ACK -> {
                Long infoId = p.getData();
                events.findRef(Jt809Event.Role.UPPER, sub.id(), Jt809EventKind.PLATFORM_INFO, infoId)
                        .ifPresent(e -> events.finish(e.getId(), Jt809Event.Status.ANSWERED, Messages.get("jt809.upper.infoAck"), sub.name(), null));
            }
            default -> record(sub, Jt809EventKind.OTHER, p.getSubType(), null, null, null,
                    Messages.get("jt809.upper.platformInfo").formatted(p.getSubType()), null, Jt809Event.Status.INFO, null);
        }
    }

    private void onVehicleMsg(UpperServer.Subordinate sub, VehicleMsg m) {
        String plate = m.getPlate() == null ? "" : m.getPlate().trim();
        int color = m.getPlateColor();
        Object data = m.getData();
        switch (m.getSubType()) {
            case ExgMsg.REGISTER -> {
                VehicleBodies.VehicleRegister r = (VehicleBodies.VehicleRegister) data;
                record(sub, Jt809EventKind.VEHICLE_REGISTER, m.getSubType(), plate, color, null,
                        Messages.get("jt809.upper.register", String.valueOf(r.producerId), String.valueOf(r.terminalModel), String.valueOf(r.terminalId)),
                        Map.of("platformId", r.platformId, "producerId", r.producerId, "terminalModel", r.terminalModel,
                                "terminalId", r.terminalId, "sim", r.simCode), Jt809Event.Status.INFO, null);
            }
            case VehicleBodies.URGE_TODO_ACK -> {
                VehicleBodies.UrgeTodoAck a = (VehicleBodies.UrgeTodoAck) data;
                String result = a.toString();
                events.findRef(Jt809Event.Role.UPPER, sub.id(), Jt809EventKind.URGE_TODO, a.supervisionId)
                        .ifPresent(e -> events.finish(e.getId(), a.result == VehicleBodies.UrgeTodoAck.PROCESSING
                                ? Jt809Event.Status.PENDING : Jt809Event.Status.ANSWERED, result, sub.name(), null));
            }
            case VehicleBodies.WARN_INFO -> {
                VehicleBodies.WarnInfo w = (VehicleBodies.WarnInfo) data;
                record(sub, Jt809EventKind.WARN_REPORT, m.getSubType(), plate, color, w.infoId,
                        Messages.get("jt809.upper.warn").formatted(VehicleBodies.warnTypeName(w.warnType), w.content),
                        Map.of("source", w.warnSource, "warnType", w.warnType,
                                "warnTime", w.warnTimeUtc.toInstant(ZoneOffset.UTC).toString()),
                        Jt809Event.Status.INFO, null);
            }
            case VehicleBodies.TAKE_PHOTO_ACK -> onPhoto(sub, plate, color, (VehicleBodies.TakePhotoAck) data);
            case VehicleBodies.STATIC_INFO_ACK -> record(sub, Jt809EventKind.STATIC_INFO, m.getSubType(), plate, color,
                    null, Messages.get("jt809.upper.staticReport"), ((VehicleBodies.StaticInfo) data).getFields(), Jt809Event.Status.INFO, null);
            default -> record(sub, Jt809EventKind.OTHER, m.getSubType(), plate, color, null,
                    Messages.get("jt809.upper.sub").formatted(m.getSubType()), null, Jt809Event.Status.INFO, null);
        }
    }

    private void onPhoto(UpperServer.Subordinate sub, String plate, int color, VehicleBodies.TakePhotoAck ack) {
        String key = null;
        if (ack.photo != null && ack.photo.length > 0) {
            try {
                key = files.put("jt809", plate + ".jpg", ack.photo);
            } catch (Exception e) {
                log.warn("保存下级 {} 的拍照应答失败", sub.name(), e);
            }
        }
        Jt809Event e = record(sub, Jt809EventKind.TAKE_PHOTO, VehicleBodies.TAKE_PHOTO_ACK, plate, color, null,
                Messages.get("jt809.upper.photoAck").formatted(ack.flag, ack.photo == null ? 0 : ack.photo.length),
                Map.of("flag", ack.flag, "lensId", ack.lensId, "size", ack.size, "format", ack.format),
                ack.flag == VehicleBodies.TakePhotoAck.DONE ? Jt809Event.Status.DONE : Jt809Event.Status.FAILED, null);
        if (key != null) {
            events.finish(e.getId(), e.getStatus(), null, sub.name(), key);
        }
    }

    // ======================= 对下级下发 =======================

    /** 查岗（0x9301），应答时限按配置，返回事件。 */
    public Jt809EventStore.View postQuery(long subordinateId, int objectType, String objectId, String question) {
        UpperServer.Subordinate sub = byId(subordinateId);
        long infoId = infoIds.incrementAndGet();
        send(sub, Jt809Message.DOWN_PLATFORM_MSG, new PlatformMsg(PlatformMsg.POST_QUERY_REQ,
                new PlatformMsg.PostQuery(objectType, objectId == null ? "" : objectId, infoId, question)));
        return events.view(record(sub, Jt809EventKind.POST_QUERY, PlatformMsg.POST_QUERY_REQ, null, null, infoId,
                question, Map.of("objectType", objectType), Jt809Event.Status.PENDING,
                clock.instant().plus(props.getPostQueryTimeout())));
    }

    /** 下发平台间报文（0x9302）。 */
    public Jt809EventStore.View sendInfo(long subordinateId, String content) {
        UpperServer.Subordinate sub = byId(subordinateId);
        long infoId = infoIds.incrementAndGet();
        send(sub, Jt809Message.DOWN_PLATFORM_MSG, new PlatformMsg(PlatformMsg.INFO_REQ,
                new PlatformMsg.PostQuery(1, "", infoId, content)));
        return events.view(record(sub, Jt809EventKind.PLATFORM_INFO, PlatformMsg.INFO_REQ, null, null, infoId, content,
                null, Jt809Event.Status.PENDING, null));
    }

    /**
     * 报警督办（0x9401）。
     *
     * @param level 0 紧急 1 一般
     */
    public Jt809EventStore.View urgeTodo(long subordinateId, String plate, int color, int warnType, Instant warnTime,
                                         Duration deadline, int level, String supervisor, String tel, String email) {
        UpperServer.Subordinate sub = byId(subordinateId);
        long id = supervisionIds.incrementAndGet();
        Instant due = clock.instant().plus(deadline);
        var urge = new VehicleBodies.UrgeTodo(2, warnType, LocalDateTime.ofInstant(warnTime, ZoneOffset.UTC), id,
                LocalDateTime.ofInstant(due, ZoneOffset.UTC), level, nz(supervisor), nz(tel), nz(email));
        send(sub, Jt809Message.DOWN_WARN_MSG, new VehicleMsg(plate, color, VehicleBodies.URGE_TODO_REQ, urge));
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("warnType", warnType);
        detail.put("level", level);
        detail.put("supervisor", nz(supervisor));
        return events.view(record(sub, Jt809EventKind.URGE_TODO, VehicleBodies.URGE_TODO_REQ, plate, color, id,
                VehicleBodies.warnTypeName(warnType), detail, Jt809Event.Status.PENDING, due));
    }

    /** 车辆拍照（0x9502）。 */
    public void takePhoto(long subordinateId, String plate, int color, int lensId, int size) {
        UpperServer.Subordinate sub = byId(subordinateId);
        send(sub, Jt809Message.DOWN_CTRL_MSG, new VehicleMsg(plate, color, VehicleBodies.TAKE_PHOTO_REQ,
                new VehicleBodies.TakePhotoReq(lensId, size)));
    }

    public Collection<UpperServer.SessionStatus> sessions() {
        return server == null ? java.util.List.of() : server.sessions();
    }

    private void send(UpperServer.Subordinate sub, int msgId, io.github.xiaowuiot.protocol.jt809.body.LinkBodies.Body body) {
        if (server == null || !server.sendDown(sub.accessCode(), msgId, body)) {
            throw new BizException(IntegrationError.JT809_SUBORDINATE_OFFLINE);
        }
    }

    private UpperServer.Subordinate byId(long id) {
        return subordinates.values().stream().filter(s -> s.id() == id).findFirst()
                .orElseThrow(() -> BizException.i18n(IntegrationError.JT809_SUBORDINATE_OFFLINE, "jt809.upper.subDisabled"));
    }

    private Jt809Event record(UpperServer.Subordinate sub, Jt809EventKind kind, int msgType, String plate,
                              Integer color, Long refId, String content, Object detail, Jt809Event.Status status,
                              Instant deadline) {
        return events.record(new Jt809EventStore.Draft(Jt809Event.Role.UPPER, sub.id(), kind, msgType, plate, color,
                refId, content, detail, status, deadline));
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /** 配置里的 proxy-protocol → 协议库的设置，没打开时为 null */
    private static io.github.xiaowuiot.protocol.codec.proxy.ProxyProtocol proxyProtocol(
            io.github.xiaowuiot.vehicle.core.config.ProxyProtocolProperties p) {
        if (p == null || !p.isEnabled()) {
            return null;
        }
        return io.github.xiaowuiot.protocol.codec.proxy.ProxyProtocol.of(p.getTrustedProxies(), p.isAllowDirect(),
                p.getHeaderTimeout() == null ? 0 : p.getHeaderTimeout().toMillis());
    }
}

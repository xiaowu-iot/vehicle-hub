package io.github.xiaowuiot.vehicle.integration.jt809.lower;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.xiaowuiot.protocol.jt809.Jt809Message;
import io.github.xiaowuiot.protocol.jt809.body.ExgMsg;
import io.github.xiaowuiot.protocol.jt809.body.PlatformMsg;
import io.github.xiaowuiot.protocol.jt809.body.VehicleBodies;
import io.github.xiaowuiot.protocol.jt809.body.VehicleMsg;
import io.github.xiaowuiot.vehicle.core.config.ProtocolZone;
import io.github.xiaowuiot.vehicle.core.command.CommandGateway;
import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.common.Ids;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubProperties;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.model.AlarmInfo;
import io.github.xiaowuiot.vehicle.core.model.DriverIdentity;
import io.github.xiaowuiot.vehicle.core.storage.FileStore;
import io.github.xiaowuiot.vehicle.integration.IntegrationError;
import io.github.xiaowuiot.vehicle.integration.IntegrationProperties;
import io.github.xiaowuiot.vehicle.integration.forward.TerminalProfiles;
import io.github.xiaowuiot.vehicle.integration.jt809.GnssConverter;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809Configs;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809Event;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809EventKind;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809EventStore;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809LinkConfig;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809LinkConfigRepository;
import io.github.xiaowuiot.vehicle.integration.jt809.WarnTypes;
import io.github.xiaowuiot.vehicle.integration.jt809.codec.Jt809Ext;
import io.github.xiaowuiot.vehicle.integration.support.ConfigChanged;
import io.github.xiaowuiot.vehicle.integration.support.IntegrationTasks;
import io.github.xiaowuiot.vehicle.integration.support.NettyResources;
import io.github.xiaowuiot.vehicle.integration.support.OutboundGuard;
import io.github.xiaowuiot.vehicle.integration.support.SecretCipher;
import io.github.xiaowuiot.vehicle.integration.support.VehicleScope;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 809 下级平台：把范围内车辆的定位、报警报给上级，处理上级的查岗、督办、拍照、监听、文本、静态信息等请求。
 * <pre>
 * 位置事件 ──▶ 首次转发先 0x1201 注册 ──▶ 0x1202 实时 / 0x1203 补报（盲区补传、断线缓存）
 * 报警产生 ──▶ 0x1402 上报；报警处理 ──▶ 0x1403 处理结果
 * 0x9301 查岗 / 0x9401 督办 ──▶ 存成待处理事件（带应答时限）──▶ 值班人员在页面回答 ──▶ 0x1301 / 0x1401
 * 0x9502 拍照 ──▶ 指令网关 0x8801 ──▶ 等终端传上照片 ──▶ 0x1502 带照片应答
 * </pre>
 * 每条链路（{@link Jt809LinkConfig}）可以对接不同的上级（省平台、市平台），各自转发不同范围的车。
 * 链路的 IO 回调里不做任何阻塞操作，查库、等终端应答都在虚拟线程里。
 */
@Slf4j
@Component
@ConditionalOnHubRole(HubRole.INTEGRATION)
@ConditionalOnProperty(prefix = "vh.integration.jt809", name = "enabled", matchIfMissing = true)
public class Jt809LowerService implements SmartLifecycle {

    /** 0x1502 拍照应答标识里的「车牌错误」，协议库没有常量。 */
    private static final int PHOTO_BAD_PLATE = 9;
    /** 809 图像格式：1 JPG 2 GIF 3 TIFF 4 PNG（待核对原文） */
    private static final int[] PHOTO_FORMAT = {1, 3, 0, 0, 0};

    private final EventBus bus;
    private final Jt809LinkConfigRepository links;
    private final Jt809EventStore events;
    private final DeviceDirectory directory;
    private final ObjectProvider<CommandGateway> gateway;
    private final FileStore files;
    private final TerminalProfiles profiles;
    private final NettyResources netty;
    private final IntegrationTasks tasks;
    private final IntegrationProperties.Jt809 props;
    private final HubProperties hub;
    private final SecretCipher cipher;
    private final JdbcTemplate jdbc;
    private final ZoneId zone;
    private final Clock clock;
    private final WarnTypes warnTypes;
    private final OutboundGuard outbound;

    private final Map<Long, Runtime> runtimes = new ConcurrentHashMap<>();
    private final Map<Long, String> startErrors = new ConcurrentHashMap<>();
    private final ReentrantLock lock = new ReentrantLock();
    private final PhotoWaiters photos = new PhotoWaiters();
    /** 上报过的报警：链路 + 报警 ID → 0x1402 的信息 ID，报警处理后用它报 0x1403。 */
    private final Cache<String, Long> reportedAlarms = Caffeine.newBuilder().maximumSize(200_000)
            .expireAfterWrite(Duration.ofDays(3)).build();
    /** 最近一次驾驶员插卡信息，回 0x120A 用。 */
    private final Cache<String, DriverIdentity> drivers = Caffeine.newBuilder().maximumSize(200_000)
            .expireAfterWrite(Duration.ofDays(2)).build();
    private volatile EventBus.Subscription subscription;
    private volatile boolean running;

    public Jt809LowerService(EventBus bus, Jt809LinkConfigRepository links, Jt809EventStore events,
                             DeviceDirectory directory, ObjectProvider<CommandGateway> gateway, FileStore files,
                             TerminalProfiles profiles, NettyResources netty, IntegrationTasks tasks,
                             IntegrationProperties props, HubProperties hub, SecretCipher cipher, JdbcTemplate jdbc,
                             ProtocolZone protocolZone, Clock clock, OutboundGuard outbound) {
        this.bus = bus;
        this.links = links;
        this.events = events;
        this.directory = directory;
        this.gateway = gateway;
        this.files = files;
        this.profiles = profiles;
        this.netty = netty;
        this.tasks = tasks;
        this.props = props.getJt809();
        this.hub = hub;
        this.cipher = cipher;
        this.jdbc = jdbc;
        this.zone = protocolZone.zone();
        this.clock = clock;
        this.warnTypes = new WarnTypes(this.props.getWarnTypes());
        this.outbound = outbound;
    }

    // ======================= 一条链路的运行时 =======================

    private final class Runtime implements LowerLink.Listener {
        final long id;
        final String name;
        final long configVersion;
        final VehicleScope scope;
        final String platformId;
        final LowerLink link;
        final Set<String> registered = ConcurrentHashMap.newKeySet();
        final Map<String, DeviceRef> pendingRegistration = new ConcurrentHashMap<>();
        final AtomicLong infoIds = new AtomicLong(LowerLink.randomInfoIdStart());
        final LongAdder locations = new LongAdder();
        final LongAdder warns = new LongAdder();
        final LongAdder skipped = new LongAdder();
        final LongAdder exchanged = new LongAdder();

        Runtime(Jt809LinkConfig c) {
            this.id = c.getId();
            this.name = c.getName();
            this.configVersion = c.getVersion();
            // 809 按车牌标识车辆，未建档的终端没有车牌，不上报
            this.scope = VehicleScope.of(c.getScopeType(), c.getScopeIds(), false);
            this.platformId = c.getPlatformId();
            Jt809Configs.CryptoKeys keys = Jt809Configs.CryptoKeys.parse(cipher.decrypt(c.getCryptoKeys()));
            this.link = new LowerLink(new LowerLink.Settings(c.getName(), c.getUpperHost(), c.getUpperPort(),
                    c.getUserId(), cipher.decrypt(c.getPassword()),
                    blank(c.getDownLinkIp()) ? hub.getPublicHost() : c.getDownLinkIp(), c.getDownLinkPort(),
                    c.getDownLinkBind(), c.getLinkTestSeconds(),
                    Jt809Configs.config(c.getAccessCode(), c.getStandard(), c.getProtocolVersion(), c.isEncrypt(), keys),
                    100_000), netty.group(), this, clock, outbound);
        }

        @Override
        public void onLoggedIn() {
            if (!pendingRegistration.isEmpty()) {
                tasks.run("809 补发车辆注册信息", () -> List.copyOf(pendingRegistration.values())
                        .forEach(d -> ensureRegistered(this, d)));
            }
        }

        @Override
        public void onDownlink(Jt809Message message) {
            tasks.run("809 处理上级消息 0x" + Integer.toHexString(message.getMsgId()), () -> handleDownlink(this, message));
        }

        @Override
        public void onMainLinkMessage(Jt809Message message) {
            tasks.run("809 处理主链路消息", () -> {
                int code = message.getBody() instanceof byte[] b && b.length > 0 ? b[0] & 0xFF : -1;
                record(this, Jt809EventKind.LINK_NOTICE, message.getMsgId(), null, null, null,
                        switch (message.getMsgId()) {
                            case Jt809Ext.DOWN_DISCONNECT_INFORM -> Messages.get("jt809.lower.mainDown").formatted(code);
                            case Jt809Ext.DOWN_CLOSELINK_INFORM -> Messages.get("jt809.lower.mainClose").formatted(code);
                            default -> Messages.get("jt809.lower.mainOther").formatted(message.getMsgId());
                        }, Map.of("code", code), Jt809Event.Status.INFO, null);
            });
        }
    }

    // ======================= 生命周期 =======================

    @Override
    public void start() {
        running = true;
        reload();
    }

    @Override
    public void stop() {
        running = false;
        lock.lock();
        try {
            unsubscribe();
            runtimes.values().forEach(r -> r.link.stop());
            runtimes.clear();
        } finally {
            lock.unlock();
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
        if (event.area() == ConfigChanged.Area.JT809_LINK && running) {
            reload();
        }
    }

    public void reload() {
        lock.lock();
        try {
            Map<Long, Jt809LinkConfig> enabled = new HashMap<>();
            links.findByEnabledTrue().forEach(c -> enabled.put(c.getId(), c));
            for (Long id : List.copyOf(runtimes.keySet())) {
                Jt809LinkConfig c = enabled.get(id);
                if (c == null || c.getVersion() != runtimes.get(id).configVersion) {
                    runtimes.remove(id).link.stop();
                }
            }
            startErrors.keySet().retainAll(enabled.keySet());
            for (Jt809LinkConfig c : enabled.values()) {
                if (runtimes.containsKey(c.getId())) {
                    continue;
                }
                try {
                    Runtime r = new Runtime(c);
                    r.registered.addAll(loadRegistered(c.getId()));
                    r.link.start();
                    runtimes.put(c.getId(), r);
                    startErrors.remove(c.getId());
                    log.info("809 链路 {} 已启动：上级 {}:{}，从链路端口 {}", c.getName(), c.getUpperHost(), c.getUpperPort(),
                            c.getDownLinkPort());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (Exception e) {
                    // 最常见的是从链路端口被占用
                    startErrors.put(c.getId(), e.getMessage() == null ? e.toString() : e.getMessage());
                    log.error("809 链路 {} 启动失败", c.getName(), e);
                }
            }
            if (runtimes.isEmpty()) {
                unsubscribe();
            } else if (subscription == null) {
                subscription = bus.subscribe(EventBus.Spec.of("jt809-lower", EventType.LOCATION, EventType.ALARM_RAISED,
                        EventType.ALARM_HANDLED, EventType.MEDIA, EventType.DRIVER).partitions(2).capacity(16_384),
                        this::onEvent);
            }
        } finally {
            lock.unlock();
        }
    }

    private void unsubscribe() {
        if (subscription != null) {
            subscription.close(Duration.ofSeconds(2));
            subscription = null;
        }
    }

    // ======================= 上报 =======================

    void onEvent(HubEvent event) {
        switch (event) {
            case HubEvent.LocationReported e -> onLocation(e);
            case HubEvent.AlarmRaised e -> onAlarm(e.alarm());
            case HubEvent.AlarmHandled e -> onAlarmHandled(e);
            case HubEvent.MediaReceived e -> photos.onMedia(e);
            case HubEvent.DriverReported e -> drivers.put(e.device().terminalId(), e.driver());
            default -> {
            }
        }
    }

    private void onLocation(HubEvent.LocationReported e) {
        DeviceRef d = e.device();
        ExgMsg.GnssData gnss = null;
        for (Runtime r : runtimes.values()) {
            if (!r.scope.matches(d)) {
                continue;
            }
            if (blank(d.plateNo())) {
                r.skipped.increment();
                continue;
            }
            if (gnss == null) {
                gnss = GnssConverter.toGnss(e.position(), zone, e.occurredAt());
            }
            ensureRegistered(r, d);
            if (e.replay()) {
                // 盲区补传的点不能当实时发，否则上级看到的轨迹会「时间倒流」
                r.link.sendHistory(d.plateNo().trim(), color(d), gnss);
            } else {
                r.link.sendLocation(d.plateNo().trim(), color(d), gnss);
            }
            r.locations.increment();
        }
    }

    /** 车辆第一次转发时先报 0x1201，告诉上级车上装的是什么终端。只报一次（记在库里）。 */
    private void ensureRegistered(Runtime r, DeviceRef d) {
        String plate = d.plateNo().trim();
        String key = plate + "|" + color(d);
        if (r.registered.contains(key)) {
            return;
        }
        if (!r.link.loggedIn()) {
            if (r.pendingRegistration.size() < 50_000) {
                r.pendingRegistration.put(key, d);
            }
            return;
        }
        TerminalProfiles.Profile p = profiles.find(d.terminalId()).orElse(null);
        String sim = d.terminalId().length() > 12 ? d.terminalId().substring(d.terminalId().length() - 12) : d.terminalId();
        var reg = new VehicleBodies.VehicleRegister(nz(r.platformId),
                p != null && !blank(p.makerId()) ? p.makerId() : "",
                p != null && !blank(p.model()) ? p.model() : "",
                p != null && !blank(p.deviceNo()) ? p.deviceNo() : tail(d.terminalId(), 7), sim);
        if (r.link.send(Jt809Message.UP_EXG_MSG, new ExgMsg(plate, color(d), ExgMsg.REGISTER, reg))) {
            r.registered.add(key);
            r.pendingRegistration.remove(key);
            tasks.run("记录 809 已注册车辆", () -> saveRegistered(r.id, plate, color(d)));
        }
    }

    private void onAlarm(AlarmInfo alarm) {
        DeviceRef d = alarm.device();
        if (blank(d.plateNo())) {
            return;
        }
        var warnType = warnTypes.map(alarm.type());
        if (warnType.isEmpty()) {
            return;
        }
        int source = switch (alarm.source()) {
            case TERMINAL, ACTIVE_SAFETY, ENERGY -> VehicleBodies.WarnInfo.SOURCE_TERMINAL;
            case PLATFORM -> VehicleBodies.WarnInfo.SOURCE_PLATFORM;
            case UPPER_PLATFORM -> 3;
        };
        String content = blank(alarm.detail()) ? alarm.typeName() : Messages.get("jt809.lower.alarmContent", alarm.typeName(), alarm.detail());
        Instant started = alarm.startedAt() != null ? alarm.startedAt() : clock.instant();
        for (Runtime r : runtimes.values()) {
            if (!r.scope.matches(d)) {
                continue;
            }
            long infoId = r.infoIds.incrementAndGet() & 0xFFFFFFFFL;
            var warn = new VehicleBodies.WarnInfo(source, warnType.getAsInt(), LocalDateTime.ofInstant(started, ZoneOffset.UTC),
                    infoId, content);
            if (r.link.send(Jt809Message.UP_WARN_MSG, new VehicleMsg(d.plateNo().trim(), color(d), VehicleBodies.WARN_INFO, warn))) {
                reportedAlarms.put(r.id + ":" + alarm.alarmId(), infoId);
                r.warns.increment();
            }
        }
    }

    /** 报过的报警被处理了：0x1403 主动上报处理结果。 */
    private void onAlarmHandled(HubEvent.AlarmHandled e) {
        AlarmInfo alarm = e.alarm();
        int result = switch (e.result() == null ? "" : e.result()) {
            case "RESOLVED", "CONFIRMED" -> VehicleBodies.UrgeTodoAck.DONE;
            case "FALSE_ALARM", "IGNORED" -> VehicleBodies.UrgeTodoAck.IGNORED;
            default -> VehicleBodies.UrgeTodoAck.PROCESSING;
        };
        for (Runtime r : runtimes.values()) {
            Long infoId = reportedAlarms.getIfPresent(r.id + ":" + alarm.alarmId());
            if (infoId != null && !blank(alarm.device().plateNo())) {
                r.link.send(Jt809Message.UP_WARN_MSG, new VehicleMsg(alarm.device().plateNo().trim(), color(alarm.device()),
                        Jt809Ext.WARN_ADPT_TODO_INFO, new Jt809Ext.WarnTodoResult(infoId, result)));
            }
        }
    }

    // ======================= 上级下发 =======================

    private void handleDownlink(Runtime r, Jt809Message msg) {
        switch (msg.getMsgId()) {
            case Jt809Message.DOWN_PLATFORM_MSG -> onPlatformMsg(r, msg.getBody());
            case Jt809Message.DOWN_WARN_MSG, Jt809Message.DOWN_CTRL_MSG, Jt809Message.DOWN_BASE_MSG ->
                    onVehicleMsg(r, Jt809Ext.complete(msg.getBody()));
            case Jt809Ext.DOWN_EXG_MSG -> {
                if (msg.getBody() instanceof byte[] body) {
                    onVehicleMsg(r, Jt809Ext.decodeVehicle(body));
                }
            }
            default -> record(r, Jt809EventKind.OTHER, msg.getMsgId(), null, null, null,
                    Messages.get("jt809.lower.slaveUnhandled").formatted(msg.getMsgId()), null, Jt809Event.Status.INFO, null);
        }
    }

    private void onPlatformMsg(Runtime r, PlatformMsg p) {
        switch (p.getSubType()) {
            case PlatformMsg.POST_QUERY_REQ -> {
                PlatformMsg.PostQuery q = p.getData();
                // 查岗必须由值班人员回答，不能自动应答：监管要检查的就是有没有人值守
                record(r, Jt809EventKind.POST_QUERY, p.getSubType(), null, null, q.infoId, q.content,
                        Map.of("objectType", q.objectType, "objectId", nz(q.objectId), "infoId", q.infoId,
                                "question", nz(q.content)),
                        Jt809Event.Status.PENDING, clock.instant().plus(props.getPostQueryTimeout()));
                log.warn("809 链路 {} 收到上级查岗 {}：{}，请值班人员在 {} 分钟内回答", r.name, q.infoId, q.content,
                        props.getPostQueryTimeout().toMinutes());
            }
            case PlatformMsg.INFO_REQ -> {
                PlatformMsg.PostQuery info = p.getData();
                record(r, Jt809EventKind.PLATFORM_INFO, p.getSubType(), null, null, info.infoId, info.content,
                        Map.of("infoId", info.infoId, "objectType", info.objectType), Jt809Event.Status.INFO, null);
                // 平台间报文的应答只表示「收到了」，可以自动回
                r.link.send(Jt809Message.UP_PLATFORM_MSG, new PlatformMsg(PlatformMsg.INFO_ACK, info.infoId));
            }
            default -> record(r, Jt809EventKind.OTHER, p.getSubType(), null, null, null,
                    Messages.get("jt809.lower.platformSub").formatted(p.getSubType()), null, Jt809Event.Status.INFO, null);
        }
    }

    private void onVehicleMsg(Runtime r, VehicleMsg m) {
        String plate = nz(m.getPlate()).trim();
        int color = m.getPlateColor();
        int sub = m.getSubType();
        Object data = m.getData();
        switch (sub) {
            case VehicleBodies.URGE_TODO_REQ -> {
                VehicleBodies.UrgeTodo u = (VehicleBodies.UrgeTodo) data;
                Map<String, Object> detail = new LinkedHashMap<>();
                detail.put("supervisionId", u.supervisionId);
                detail.put("warnSource", u.warnSource);
                detail.put("warnType", u.warnType);
                detail.put("warnTime", LowerLink.utc(u.warnTimeUtc).toString());
                detail.put("deadline", LowerLink.utc(u.deadlineUtc).toString());
                detail.put("level", Messages.get(u.level == 0 ? "jt809.lower.level.urgent" : "jt809.lower.level.normal"));
                detail.put("supervisor", nz(u.supervisor));
                detail.put("tel", nz(u.tel));
                detail.put("email", nz(u.email));
                record(r, Jt809EventKind.URGE_TODO, sub, plate, color, u.supervisionId,
                        Messages.get("jt809.lower.urge").formatted(VehicleBodies.warnTypeName(u.warnType), nz(u.supervisor).trim()), detail,
                        Jt809Event.Status.PENDING, LowerLink.utc(u.deadlineUtc));
                log.warn("809 链路 {} 收到报警督办 {}：{}", r.name, plate, u);
            }
            case Jt809Ext.WARN_INFORM_TIPS, Jt809Ext.WARN_EXG_INFORM -> {
                if (data instanceof Jt809Ext.WarnTips w) {
                    record(r, Jt809EventKind.WARN_NOTICE, sub, plate, color, null,
                            Messages.get("jt809.lower.warnTip").formatted(VehicleBodies.warnTypeName(w.warnType()), w.content()),
                            Map.of("source", w.source(), "warnType", w.warnType(), "time", w.time().toString()),
                            Jt809Event.Status.INFO, null);
                }
            }
            case VehicleBodies.TAKE_PHOTO_REQ -> takePhoto(r, plate, color, (VehicleBodies.TakePhotoReq) data);
            case Jt809Ext.CTRL_MONITOR_REQ -> monitor(r, plate, color, (Jt809Ext.MonitorReq) data);
            case Jt809Ext.CTRL_TEXT_REQ -> text(r, plate, color, (Jt809Ext.TextReq) data);
            case Jt809Ext.CTRL_TRAVEL_REQ -> travel(r, plate, color, (Jt809Ext.Code) data);
            case Jt809Ext.CTRL_EMERGENCY_REQ -> emergency(r, plate, color, (Jt809Ext.Emergency) data);
            case VehicleBodies.STATIC_INFO_REQ -> staticInfo(r, plate, color);
            case Jt809Ext.EXG_RETURN_STARTUP, Jt809Ext.EXG_RETURN_END -> {
                int reason = data instanceof Jt809Ext.Code c ? c.code() : -1;
                boolean start = sub == Jt809Ext.EXG_RETURN_STARTUP;
                record(r, Jt809EventKind.EXCHANGE_CONTROL, sub, plate, color, null,
                        Messages.get(start ? "jt809.lower.exchangeStart" : "jt809.lower.exchangeEnd").formatted(reason),
                        Map.of("reason", reason), Jt809Event.Status.DONE, null);
                // 我方本来就在持续上报范围内车辆的定位，这里只需应答（2011 版应答无数据体，待核对原文）
                r.link.send(Jt809Message.UP_EXG_MSG, new ExgMsg(plate, color,
                        start ? Jt809Ext.EXG_RETURN_STARTUP_ACK : Jt809Ext.EXG_RETURN_END_ACK, null));
            }
            case Jt809Ext.EXG_APPLY_MONITOR_STARTUP_ACK, Jt809Ext.EXG_APPLY_MONITOR_END_ACK, Jt809Ext.EXG_APPLY_HISTORY_ACK -> {
                int result = data instanceof Jt809Ext.Code c ? c.code() : -1;
                record(r, Jt809EventKind.EXCHANGE_REPLY, sub, plate, color, null,
                        Messages.get("jt809.lower.exchangeReply").formatted(sub, result), Map.of("result", result), Jt809Event.Status.INFO, null);
            }
            case Jt809Ext.EXG_REPORT_DRIVER_INFO -> driverInfo(r, plate, color);
            case Jt809Ext.EXG_TAKE_WAYBILL -> {
                // 平台没有电子运单数据（808 的 0x0701 没进核心事件模型），回空运单，记下来
                r.link.send(Jt809Message.UP_EXG_MSG, new ExgMsg(plate, color, Jt809Ext.EXG_TAKE_WAYBILL_ACK,
                        new Jt809Ext.LengthText("")));
                record(r, Jt809EventKind.WAYBILL, sub, plate, color, null, Messages.get("jt809.lower.waybill"),
                        null, Jt809Event.Status.DONE, null);
            }
            case Jt809Ext.EXG_CAR_LOCATION, Jt809Ext.EXG_HISTORY_ARCOSSAREA -> r.exchanged.increment();
            case Jt809Ext.EXG_CAR_INFO -> record(r, Jt809EventKind.STATIC_INFO, sub, plate, color, null,
                    Messages.get("jt809.lower.staticExchange"), data instanceof VehicleBodies.StaticInfo s ? s.getFields() : null,
                    Jt809Event.Status.INFO, null);
            default -> record(r, Jt809EventKind.OTHER, sub, plate, color, null,
                    Messages.get("jt809.lower.unhandledSub").formatted(sub), null, Jt809Event.Status.INFO, null);
        }
    }

    /** 0x9502 → 0x8801 拍照 → 等照片 → 0x1502 带照片应答。 */
    private void takePhoto(Runtime r, String plate, int color, VehicleBodies.TakePhotoReq req) {
        Jt809Event ev = record(r, Jt809EventKind.TAKE_PHOTO, VehicleBodies.TAKE_PHOTO_REQ, plate, color, null,
                Messages.get("jt809.lower.photoAsk").formatted(req.lensId, req.size),
                Map.of("lensId", req.lensId, "size", req.size), Jt809Event.Status.PENDING, null);
        Optional<DeviceRef> device = directory.findByPlate(plate, color);
        if (device.isEmpty()) {
            photoAck(r, plate, color, req, PHOTO_BAD_PLATE, null, null);
            events.finish(ev.getId(), Jt809Event.Status.FAILED, Messages.get("jt809.lower.noVehicle"), "system", null);
            return;
        }
        String terminalId = device.get().terminalId();
        int channel = req.lensId == 0 ? 1 : req.lensId;
        Instant sentAt = clock.instant();
        var media = photos.await(terminalId, req.lensId, sentAt, props.getPhotoTimeout());
        Outcome o = execute(terminalId, new DeviceCommand.TakePhoto(channel, 1, 0, false, req.size == 0 ? 1 : req.size, 5));
        if (!o.ok()) {
            media.cancel(false);
            photoAck(r, plate, color, req, o.offline() ? VehicleBodies.TakePhotoAck.OFFLINE : VehicleBodies.TakePhotoAck.FAILED,
                    null, null);
            events.finish(ev.getId(), Jt809Event.Status.FAILED, o.error(), "system", null);
            return;
        }
        try {
            HubEvent.MediaReceived m = media.get();
            byte[] photo;
            try (InputStream in = files.open(m.fileKey()).orElseThrow(() -> new IOException(Messages.get("jt809.lower.photoFileMissing", m.fileKey())))) {
                photo = in.readAllBytes();
            }
            if (photo.length > 60 * 1024) {
                log.warn("809 链路 {} 拍照应答照片 {} 字节，接近单帧上限，部分上级平台可能收不了", r.name, photo.length);
            }
            ExgMsg.GnssData gnss = m.position() != null ? GnssConverter.toGnss(m.position(), zone, m.occurredAt()) : null;
            int format = m.format() >= 0 && m.format() < PHOTO_FORMAT.length && PHOTO_FORMAT[m.format()] > 0
                    ? PHOTO_FORMAT[m.format()] : VehicleBodies.TakePhotoAck.FORMAT_JPG;
            photoAck(r, plate, color, req, VehicleBodies.TakePhotoAck.DONE, gnss, photo, format);
            events.finish(ev.getId(), Jt809Event.Status.DONE, Messages.get("jt809.lower.photoSent").formatted(photo.length), "system", m.fileKey());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | IOException | RuntimeException e) {
            photoAck(r, plate, color, req, VehicleBodies.TakePhotoAck.FAILED, null, null);
            String reason = e instanceof ExecutionException ee && ee.getCause() instanceof TimeoutException
                    ? Messages.get("jt809.lower.photoTimeout") : Messages.get("jt809.lower.photoReadFailed", String.valueOf(e.getMessage()));
            events.finish(ev.getId(), Jt809Event.Status.FAILED, reason, "system", null);
        }
    }

    private void photoAck(Runtime r, String plate, int color, VehicleBodies.TakePhotoReq req, int flag,
                          ExgMsg.GnssData gnss, byte[] photo) {
        photoAck(r, plate, color, req, flag, gnss, photo, VehicleBodies.TakePhotoAck.FORMAT_JPG);
    }

    private void photoAck(Runtime r, String plate, int color, VehicleBodies.TakePhotoReq req, int flag,
                          ExgMsg.GnssData gnss, byte[] photo, int format) {
        var ack = new VehicleBodies.TakePhotoAck(flag, gnss != null ? gnss : emptyGnss(), req.lensId, req.size, format,
                photo == null ? new byte[0] : photo);
        if (!r.link.send(Jt809Message.UP_CTRL_MSG, new VehicleMsg(plate, color, VehicleBodies.TAKE_PHOTO_ACK, ack))) {
            log.warn("809 链路 {} 拍照应答发送失败（主链路未登录）：{}", r.name, plate);
        }
    }

    /** 0x9501 单向监听 → 0x8400 监听回拨 → 0x1501。 */
    private void monitor(Runtime r, String plate, int color, Jt809Ext.MonitorReq req) {
        String tel = nz(req.tel()).trim();
        commandAndReply(r, plate, color, Jt809EventKind.MONITOR, Jt809Ext.CTRL_MONITOR_REQ, Messages.get("jt809.lower.monitor", tel),
                Map.of("tel", tel), null, new DeviceCommand.CallBack(true, tel),
                ok -> new VehicleMsg(plate, color, Jt809Ext.CTRL_MONITOR_ACK, new Jt809Ext.Code(ok.ok() ? 0 : 1)));
    }

    /** 0x9503 下发车辆报文 → 0x8300 文本 → 0x1503。 */
    private void text(Runtime r, String plate, int color, Jt809Ext.TextReq req) {
        int flags = (req.priority() == 0 ? DeviceCommand.SendText.EMERGENCY : 0) | DeviceCommand.SendText.DISPLAY
                | DeviceCommand.SendText.TTS;
        commandAndReply(r, plate, color, Jt809EventKind.TEXT, Jt809Ext.CTRL_TEXT_REQ, nz(req.content()),
                Map.of("msgId", req.msgId(), "priority", req.priority()), req.msgId(),
                new DeviceCommand.SendText(flags, 1, nz(req.content())),
                ok -> new VehicleMsg(plate, color, Jt809Ext.CTRL_TEXT_ACK, new Jt809Ext.TextAck(req.msgId(), ok.ok() ? 0 : 1)));
    }

    /** 0x9504 上报行驶记录 → 0x8700 采集 → 0x1504（数据块取终端应答里的原始字节，取不到回空）。 */
    private void travel(Runtime r, String plate, int color, Jt809Ext.Code cmd) {
        commandAndReply(r, plate, color, Jt809EventKind.TRAVEL_RECORD, Jt809Ext.CTRL_TRAVEL_REQ,
                Messages.get("jt809.lower.travel").formatted(cmd.code()), Map.of("command", cmd.code()), null,
                new DeviceCommand.CollectRecorder(cmd.code(), null),
                ok -> new VehicleMsg(plate, color, Jt809Ext.CTRL_TRAVEL_ACK, new Jt809Ext.TravelAck(cmd.code(),
                        ok.reply() != null && ok.reply().body() instanceof byte[] b ? b : null)));
    }

    /** 0x9505 应急接入 → 0x8105 命令字 2「连接指定服务器」→ 0x1505。参数串格式按 808 0x8105，待核对原文。 */
    private void emergency(Runtime r, String plate, int color, Jt809Ext.Emergency e) {
        long minutes = Math.max(1, Duration.between(clock.instant(), e.endTime()).toMinutes());
        String args = String.join(";", "0", nz(e.authCode()).trim(), nz(e.apn()).trim(), nz(e.username()).trim(),
                nz(e.password()).trim(), nz(e.serverIp()).trim(), String.valueOf(e.tcpPort()), String.valueOf(e.udpPort()),
                String.valueOf(minutes));
        commandAndReply(r, plate, color, Jt809EventKind.EMERGENCY_ACCESS, Jt809Ext.CTRL_EMERGENCY_REQ,
                Messages.get("jt809.lower.emergency", nz(e.serverIp()).trim(), String.valueOf(e.tcpPort())),
                Map.of("serverIp", nz(e.serverIp()).trim(), "tcpPort", e.tcpPort(), "udpPort", e.udpPort(),
                        "endTime", e.endTime().toString()), null,
                new DeviceCommand.ControlTerminal(2, args),
                ok -> new VehicleMsg(plate, color, Jt809Ext.CTRL_EMERGENCY_ACK, new Jt809Ext.Code(ok.ok() ? 0 : 1)));
    }

    private void commandAndReply(Runtime r, String plate, int color, Jt809EventKind kind, int sub, String content,
                                 Map<String, Object> detail, Long refId, DeviceCommand command,
                                 java.util.function.Function<Outcome, VehicleMsg> reply) {
        Jt809Event ev = record(r, kind, sub, plate, color, refId, content, detail, Jt809Event.Status.PENDING, null);
        Outcome o = directory.findByPlate(plate, color)
                .map(d -> execute(d.terminalId(), command))
                .orElseGet(() -> new Outcome(false, false, null, Messages.get("jt809.lower.noVehicle")));
        // 监听、文本、行驶记录、应急接入的应答都在车辆监管类 0x1500 下
        r.link.send(Jt809Message.UP_CTRL_MSG, reply.apply(o));
        events.finish(ev.getId(), o.ok() ? Jt809Event.Status.DONE : Jt809Event.Status.FAILED,
                o.ok() ? Messages.get("jt809.lower.terminalDone") : o.error(), "system", null);
    }

    /** 0x9601 → 0x1601：车辆静态信息（键:=值;）。没有这辆车时按协议库的做法不回。 */
    private void staticInfo(Runtime r, String plate, int color) {
        Optional<DeviceRef> device = directory.findByPlate(plate, color);
        record(r, Jt809EventKind.STATIC_INFO, VehicleBodies.STATIC_INFO_REQ, plate, color, null,
                Messages.get(device.isPresent() ? "jt809.lower.staticReported" : "jt809.lower.noVehicleNoReply"), null,
                device.isPresent() ? Jt809Event.Status.DONE : Jt809Event.Status.FAILED, null);
        device.ifPresent(d -> {
            Map<String, String> fields = new LinkedHashMap<>();
            fields.put("VIN", blank(d.vin()) ? plate : d.vin());
            fields.put("VEHICLE_COLOR", String.valueOf(color));
            r.link.send(Jt809Message.UP_BASE_MSG, new VehicleMsg(plate, color, VehicleBodies.STATIC_INFO_ACK,
                    new VehicleBodies.StaticInfo(fields)));
        });
    }

    /** 0x920A → 0x120A：最近一次插卡的驾驶员。没有记录时回空字段。 */
    private void driverInfo(Runtime r, String plate, int color) {
        DriverIdentity d = directory.findByPlate(plate, color).map(x -> drivers.getIfPresent(x.terminalId())).orElse(null);
        var body = d == null ? new Jt809Ext.DriverInfo("", "", "", "")
                : new Jt809Ext.DriverInfo(d.name(), nz(d.idCardNo()), nz(d.certificateNo()), nz(d.issuer()));
        r.link.send(Jt809Message.UP_EXG_MSG, new ExgMsg(plate, color, Jt809Ext.EXG_REPORT_DRIVER_INFO_ACK, body));
        record(r, Jt809EventKind.DRIVER_INFO, Jt809Ext.EXG_REPORT_DRIVER_INFO, plate, color, null,
                d == null ? Messages.get("jt809.lower.driverEmpty") : Messages.get("jt809.lower.driverReported", d.name()), null,
                Jt809Event.Status.DONE, null);
    }

    // ======================= 值班人员操作 =======================

    /** 回答查岗：0x1301，信息 ID 原样带回。过了时限也允许回答（迟答好过不答），状态记为已应答。 */
    public void answerPostQuery(long eventId, String answer, String operator) {
        Jt809Event ev = events.get(eventId);
        if (ev.getRole() != Jt809Event.Role.LOWER || ev.getKind() != Jt809EventKind.POST_QUERY
                || ev.getStatus() == Jt809Event.Status.ANSWERED) {
            throw BizException.i18n(IntegrationError.JT809_EVENT_STATE, "jt809.event.notPostQuery");
        }
        Map<String, Object> detail = events.view(ev).detail();
        int objectType = detail == null ? 1 : ((Number) detail.getOrDefault("objectType", 1)).intValue();
        String objectId = detail == null ? "" : String.valueOf(detail.getOrDefault("objectId", ""));
        if (!runtime(ev.getLinkId()).link.send(Jt809Message.UP_PLATFORM_MSG, new PlatformMsg(PlatformMsg.POST_QUERY_ACK,
                new PlatformMsg.PostQuery(objectType, objectId, ev.getRefId(), answer)))) {
            throw new BizException(IntegrationError.JT809_LINK_OFFLINE);
        }
        events.finish(eventId, Jt809Event.Status.ANSWERED, answer, operator, null);
        log.info("809 查岗 {} 已由 {} 回答：{}", ev.getRefId(), operator, answer);
    }

    /**
     * 应答报警督办：0x1401。
     *
     * @param result 0 处理中 1 已处理完毕 2 不作处理 3 将来处理；「处理中」之后还要再报最终结果，状态保持待处理
     */
    public void answerSupervision(long eventId, int result, String remark, String operator) {
        Jt809Event ev = events.get(eventId);
        if (ev.getRole() != Jt809Event.Role.LOWER || ev.getKind() != Jt809EventKind.URGE_TODO
                || ev.getStatus() == Jt809Event.Status.ANSWERED) {
            throw BizException.i18n(IntegrationError.JT809_EVENT_STATE, "jt809.event.notUrge");
        }
        if (result < 0 || result > 3) {
            throw BizException.badRequest(Messages.get("jt809.urge.resultRange"));
        }
        if (!runtime(ev.getLinkId()).link.send(Jt809Message.UP_WARN_MSG, new VehicleMsg(ev.getPlateNo(),
                ev.getPlateColor() == null ? 0 : ev.getPlateColor(), VehicleBodies.URGE_TODO_ACK,
                new VehicleBodies.UrgeTodoAck(ev.getRefId(), result)))) {
            throw new BizException(IntegrationError.JT809_LINK_OFFLINE);
        }
        String answer = Messages.get("jt809.lower.supervision." + result);
        if (!blank(remark)) {
            answer = Messages.get("jt809.lower.supervisionAnswer", answer, remark);
        }
        events.finish(eventId, result == VehicleBodies.UrgeTodoAck.PROCESSING ? Jt809Event.Status.PENDING
                : Jt809Event.Status.ANSWERED, answer, operator, null);
    }

    /** 申请交换 / 取消交换 / 补发指定车辆的定位（0x1207 / 0x1208 / 0x1209）。 */
    public void requestExchange(long linkId, int subType, String plate, int color, Instant from, Instant to) {
        Object body = switch (subType) {
            case Jt809Ext.EXG_APPLY_MONITOR_STARTUP, Jt809Ext.EXG_APPLY_HISTORY -> {
                if (from == null || to == null || !to.isAfter(from)) {
                    throw BizException.badRequest(Messages.get("jt809.exchange.badRange"));
                }
                yield new Jt809Ext.TimeRange(from, to);
            }
            case Jt809Ext.EXG_APPLY_MONITOR_END -> null;
            default -> throw BizException.badRequest(Messages.get("jt809.exchange.onlySubTypes"));
        };
        if (!runtime(linkId).link.send(Jt809Message.UP_EXG_MSG, new ExgMsg(plate.trim(), color, subType, body))) {
            throw new BizException(IntegrationError.JT809_LINK_OFFLINE);
        }
    }

    // ======================= 状态 =======================

    /**
     * @param registered 已上传注册信息的车辆数
     * @param locations  上报的定位数（含缓存）
     * @param skipped    范围内但没有车牌、无法上报的定位数
     * @param exchanged  上级转来的其他平台车辆定位数
     * @param startError 启动失败的原因（如从链路端口被占用）
     */
    public record LinkRuntime(long linkId, boolean running, LowerLink.Status link, int registered, long locations,
                              long warns, long skipped, long exchanged, String startError) {
    }

    public LinkRuntime linkRuntime(long linkId) {
        Runtime r = runtimes.get(linkId);
        if (r == null) {
            return new LinkRuntime(linkId, false, null, 0, 0, 0, 0, 0, startErrors.get(linkId));
        }
        return new LinkRuntime(linkId, true, r.link.status(), r.registered.size(), r.locations.sum(), r.warns.sum(),
                r.skipped.sum(), r.exchanged.sum(), null);
    }

    private Runtime runtime(long linkId) {
        Runtime r = runtimes.get(linkId);
        if (r == null) {
            throw BizException.i18n(IntegrationError.JT809_LINK_OFFLINE, "jt809.link.notRunning");
        }
        return r;
    }

    // ======================= 工具 =======================

    /**
     * 指令执行结果。
     *
     * @param offline 终端不在线
     */
    private record Outcome(boolean ok, boolean offline, CommandReply reply, String error) {
    }

    /** 在虚拟线程里同步等终端应答。 */
    private Outcome execute(String terminalId, DeviceCommand command) {
        CommandGateway gw = gateway.getIfAvailable();
        if (gw == null) {
            return new Outcome(false, false, null, Messages.get("jt809.lower.noGateway"));
        }
        try {
            CommandReply reply = gw.send(terminalId, command, props.getCommandTimeout())
                    .get(props.getCommandTimeout().toMillis() + 5_000, TimeUnit.MILLISECONDS);
            return new Outcome(reply.success(), false, reply, reply.success() ? null : Messages.get("jt809.lower.terminalReply", String.valueOf(reply.status())));
        } catch (ExecutionException e) {
            boolean offline = e.getCause() instanceof BizException b && b.getError() == CommonError.DEVICE_OFFLINE;
            return new Outcome(false, offline, null, offline ? Messages.get("jt809.lower.terminalOffline") : String.valueOf(e.getCause().getMessage()));
        } catch (TimeoutException e) {
            return new Outcome(false, false, null, Messages.get("jt809.lower.terminalTimeout"));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Outcome(false, false, null, Messages.get("jt809.lower.interrupted"));
        } catch (RuntimeException e) {
            return new Outcome(false, false, null, e.getMessage());
        }
    }

    private Jt809Event record(Runtime r, Jt809EventKind kind, int msgType, String plate, Integer color, Long refId,
                              String content, Object detail, Jt809Event.Status status, Instant deadline) {
        return events.record(new Jt809EventStore.Draft(Jt809Event.Role.LOWER, r.id, kind, msgType, plate, color,
                refId, content, detail, status, deadline));
    }

    private List<String> loadRegistered(long linkId) {
        return jdbc.query("SELECT plate_no, plate_color FROM vh_jt809_registered WHERE link_id = ?",
                (rs, i) -> rs.getString(1) + "|" + rs.getInt(2), linkId);
    }

    private void saveRegistered(long linkId, String plate, int color) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        try {
            jdbc.update("INSERT INTO vh_jt809_registered (id, link_id, plate_no, plate_color, created_at, updated_at, version) "
                    + "VALUES (?, ?, ?, ?, ?, ?, 0)", Ids.next(), linkId, plate, color, now, now);
        } catch (DuplicateKeyException ignored) {
            // 已经记过了
        }
    }

    private ExgMsg.GnssData emptyGnss() {
        return new ExgMsg.GnssData(0, LocalDateTime.now(clock.withZone(zone)).withNano(0), 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }

    /** 车牌颜色缺失时按 JT/T 415 的「其他」报。 */
    private static int color(DeviceRef d) {
        return d.plateColor() == null ? 9 : d.plateColor();
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String tail(String s, int n) {
        return s.length() <= n ? s : s.substring(s.length() - n);
    }
}

package io.github.xiaowuiot.vehicle.access.gb28181;

import io.github.xiaowuiot.protocol.gb28181.manscdp.Catalog;
import io.github.xiaowuiot.protocol.gb28181.manscdp.CatalogItem;
import io.github.xiaowuiot.protocol.gb28181.manscdp.DeviceInfo;
import io.github.xiaowuiot.protocol.gb28181.manscdp.MobilePosition;
import io.github.xiaowuiot.protocol.gb28181.manscdp.PtzCmd;
import io.github.xiaowuiot.protocol.gb28181.sdp.MediaTransport;
import io.github.xiaowuiot.protocol.gb28181.server.Credential;
import io.github.xiaowuiot.protocol.gb28181.server.Gb28181Exception;
import io.github.xiaowuiot.protocol.gb28181.server.Gb28181Listener;
import io.github.xiaowuiot.protocol.gb28181.server.Gb28181SipServer;
import io.github.xiaowuiot.protocol.gb28181.server.InviteRequest;
import io.github.xiaowuiot.protocol.gb28181.server.InviteSession;
import io.github.xiaowuiot.protocol.gb28181.server.SipDevice;
import io.github.xiaowuiot.protocol.gb28181.server.SipTap;
import io.github.xiaowuiot.protocol.gb28181.sip.SipMessage;
import io.github.xiaowuiot.protocol.gb28181.sip.SipResponse;
import io.github.xiaowuiot.protocol.gb28181.sip.Transport;
import io.github.xiaowuiot.vehicle.access.AccessProperties;
import io.github.xiaowuiot.vehicle.access.metrics.AccessMetrics;
import io.github.xiaowuiot.vehicle.access.rawlog.InMemoryRawMessageLog;
import io.github.xiaowuiot.vehicle.access.session.AccessProtocol;
import io.github.xiaowuiot.vehicle.access.session.DeviceResolver;
import io.github.xiaowuiot.vehicle.access.session.SessionSource;
import io.github.xiaowuiot.vehicle.access.support.BlockingTasks;
import io.github.xiaowuiot.vehicle.access.support.ManagedServer;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.device.DeviceSession;
import io.github.xiaowuiot.vehicle.core.device.Protocol;
import io.github.xiaowuiot.vehicle.core.device.RawMessageLog.Direction;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.gb28181.GbChannelInfo;
import io.github.xiaowuiot.vehicle.core.gb28181.GbCredentials;
import io.github.xiaowuiot.vehicle.core.gb28181.GbInvite;
import io.github.xiaowuiot.vehicle.core.gb28181.GbMediaTarget;
import io.github.xiaowuiot.vehicle.core.gb28181.GbPtz;
import io.github.xiaowuiot.vehicle.core.gb28181.GbReport;
import io.github.xiaowuiot.vehicle.core.gb28181.GbServerStatus;
import io.github.xiaowuiot.vehicle.core.gb28181.GbSignaling;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.model.Position;
import lombok.extern.slf4j.Slf4j;

import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;

/**
 * GB/T 28181 接入服务：协议库的 {@link Gb28181SipServer}（SIP 编解码、事务、注册鉴权、目录汇总）加上平台这边的事：
 * <ul>
 *   <li>注册凭据：国标设备表里的单独密码优先，没有用「国标接入」的默认密码；未登记的设备按「自动接入」决定放不放行；</li>
 *   <li>会话：设备在线列表挂进 {@code SessionRegistry}（{@link SessionSource}），上下线发 {@link HubEvent.DeviceConnected} /
 *       {@link HubEvent.DeviceDisconnected}，和别的协议一样；</li>
 *   <li>上线后自动查目录、设备信息，订阅移动位置；目录、设备信息、挂断以 {@link GbReport} 发到总线，位置发
 *       {@link HubEvent.LocationReported}；</li>
 *   <li>每条 SIP 报文记进原始报文日志；</li>
 *   <li>对其他模块实现 {@link GbSignaling}（点播、挂断、云台、刷新目录）。</li>
 * </ul>
 * 服务编码、域、地址、端口在启动时读取，改了要重启。
 */
@Slf4j
public class Gb28181AccessServer extends ManagedServer implements GbSignaling, SessionSource {

    private static final AccessProtocol PROTOCOL = AccessProtocol.GB28181;

    private final AccessProperties.Gb28181 config;
    private final Supplier<GbAccessSettings> settings;
    private final GbCredentials credentials;
    private final DeviceResolver resolver;
    private final InMemoryRawMessageLog rawLog;
    private final EventBus bus;
    private final AccessMetrics metrics;
    private final BlockingTasks blocking;
    private final ZoneId protocolZone;
    private final Clock clock;
    private final String nodeId;
    private volatile Gb28181SipServer server;
    private volatile GbAccessSettings startedWith;

    public Gb28181AccessServer(AccessProperties.Gb28181 config, Supplier<GbAccessSettings> settings,
                               GbCredentials credentials, DeviceResolver resolver, InMemoryRawMessageLog rawLog,
                               EventBus bus, AccessMetrics metrics, BlockingTasks blocking, ZoneId protocolZone,
                               Clock clock, String nodeId) {
        this.config = config;
        this.settings = settings;
        this.credentials = credentials;
        this.resolver = resolver;
        this.rawLog = rawLog;
        this.bus = bus;
        this.metrics = metrics;
        this.blocking = blocking;
        this.protocolZone = protocolZone;
        this.clock = clock;
        this.nodeId = nodeId;
    }

    @Override
    public String name() {
        return "GB/T 28181 接入服务";
    }

    @Override
    protected void doStart() throws InterruptedException {
        GbAccessSettings s = settings.get();
        Gb28181SipServer sip = Gb28181SipServer.builder()
                .serverId(s.serverId())
                .domain(s.domain())
                .host(s.host())
                .bindAddress(config.getBindAddress())
                .port(s.port())
                .udp(config.isUdp())
                .tcp(config.isTcp())
                .keepaliveTimeoutSeconds(config.getKeepaliveTimeoutSeconds())
                .workerThreads(config.getWorkerThreads())
                .userAgent("vehicle-hub")
                .clock(clock.withZone(protocolZone))
                // 查凭据可能要查库，放到虚拟线程上，不占 IO 线程
                .authenticator((deviceId, register, remote) -> blocking.submit(() -> credential(deviceId)))
                .listener(new Listener())
                .tap(new Tap())
                .build();
        sip.start();
        server = sip;
        startedWith = s;
        if (sip.getTcpServer() != null) {
            metrics.bindServer(PROTOCOL.protocol().name(), sip.getTcpServer());
        }
    }

    @Override
    protected void doStop() {
        Gb28181SipServer s = server;
        if (s != null) {
            s.stop();
        }
    }

    /** 实际监听的端口（配置成 0 时由系统分配）。 */
    public int port() {
        Gb28181SipServer s = server;
        return s == null ? 0 : s.getPort();
    }

    /** 生效的设置和运行状态；服务编码、域、地址、端口和启动时不一样时提示要重启。 */
    @Override
    public Optional<GbServerStatus> status() {
        GbAccessSettings s = settings.get();
        GbAccessSettings started = startedWith;
        boolean restart = started != null && (!Objects.equals(started.serverId(), s.serverId())
                || !Objects.equals(started.domain(), s.domain()) || !Objects.equals(started.host(), s.host())
                || started.port() != s.port());
        return Optional.of(new GbServerStatus(isRunning(), s.serverId(), s.domain(), s.host(), port(),
                config.isUdp(), config.isTcp(), !s.defaultPassword().isEmpty(), s.autoRegister(), s.authAlgorithm(),
                s.positionInterval(), config.getKeepaliveTimeoutSeconds(), count(), restart));
    }

    /** 协议库的服务，测试和监控用。 */
    public Gb28181SipServer delegate() {
        return server;
    }

    // ======================= 注册凭据 =======================

    Credential credential(String deviceId) {
        GbAccessSettings s = settings.get();
        GbCredentials.Lookup found = credentials.lookup(deviceId);
        String defaultPassword = s.defaultPassword() == null ? "" : s.defaultPassword();
        return switch (found.status()) {
            case DISABLED -> Credential.reject("设备已停用");
            case ALLOWED -> {
                String password = found.password() != null && !found.password().isEmpty() ? found.password()
                        : defaultPassword;
                yield password.isEmpty() ? Credential.reject("设备没有设置密码，也没有默认密码")
                        : Credential.password(password, s.authAlgorithm());
            }
            case UNKNOWN -> {
                if (!s.autoRegister()) {
                    yield Credential.reject("设备没有登记，自动接入已关闭");
                }
                yield defaultPassword.isEmpty() ? Credential.reject("没有配置默认密码")
                        : Credential.password(defaultPassword, s.authAlgorithm());
            }
        };
    }

    // ======================= GbSignaling =======================

    @Override
    public boolean online(String deviceId) {
        Gb28181SipServer s = server;
        return s != null && s.device(deviceId) != null;
    }

    @Override
    public CompletableFuture<GbInvite> invite(String deviceId, String channelId, GbMediaTarget target) {
        MediaTransport transport = target.transport() == GbMediaTarget.Transport.TCP_PASSIVE
                ? MediaTransport.TCP_PASSIVE : MediaTransport.UDP;
        return call(s -> s.invite(deviceId, channelId,
                new InviteRequest(target.ip(), target.port(), target.ssrc(), transport)))
                .thenApply(session -> new GbInvite(deviceId, channelId, session.callId(), session.answerSsrc()));
    }

    @Override
    public CompletableFuture<Void> bye(String callId) {
        Gb28181SipServer s = server;
        return s == null ? CompletableFuture.completedFuture(null) : s.bye(callId);
    }

    @Override
    public CompletableFuture<Void> ptz(String deviceId, String channelId, GbPtz ptz) {
        return call(s -> s.ptz(deviceId, channelId, ptzCmd(ptz)));
    }

    @Override
    public CompletableFuture<Void> refreshCatalog(String deviceId) {
        // 结果在 Listener.onCatalog 里发事件，这里只等设备收到请求（不等目录收齐，大 NVR 要几十秒）
        return call(s -> {
            CompletableFuture<Catalog> f = s.queryCatalog(deviceId);
            return f.isDone() ? f.thenApply(c -> (Void) null) : CompletableFuture.<Void>completedFuture(null);
        });
    }

    @Override
    public CompletableFuture<Void> refreshDeviceInfo(String deviceId) {
        return call(s -> s.queryDeviceInfo(deviceId).thenApply(i -> (Void) null));
    }

    static PtzCmd ptzCmd(GbPtz ptz) {
        int speed = ptz.speed();
        int zoomSpeed = Math.clamp(Math.round(speed * 15f / 255f), 1, 15);
        return switch (ptz.action()) {
            case UP -> PtzCmd.move(0, 1, 0, speed, 0);
            case DOWN -> PtzCmd.move(0, -1, 0, speed, 0);
            case LEFT -> PtzCmd.move(-1, 0, 0, speed, 0);
            case RIGHT -> PtzCmd.move(1, 0, 0, speed, 0);
            case UP_LEFT -> PtzCmd.move(-1, 1, 0, speed, 0);
            case UP_RIGHT -> PtzCmd.move(1, 1, 0, speed, 0);
            case DOWN_LEFT -> PtzCmd.move(-1, -1, 0, speed, 0);
            case DOWN_RIGHT -> PtzCmd.move(1, -1, 0, speed, 0);
            case ZOOM_IN -> PtzCmd.move(0, 0, 1, 0, zoomSpeed);
            case ZOOM_OUT -> PtzCmd.move(0, 0, -1, 0, zoomSpeed);
            case FOCUS_NEAR -> PtzCmd.focusIris(-1, 0, speed);
            case FOCUS_FAR -> PtzCmd.focusIris(1, 0, speed);
            case IRIS_OPEN -> PtzCmd.focusIris(0, 1, speed);
            case IRIS_CLOSE -> PtzCmd.focusIris(0, -1, speed);
            case STOP -> PtzCmd.stop();
        };
    }

    private <T> CompletableFuture<T> call(java.util.function.Function<Gb28181SipServer, CompletableFuture<T>> op) {
        Gb28181SipServer s = server;
        if (s == null) {
            return CompletableFuture.failedFuture(new BizException(CommonError.DEVICE_OFFLINE));
        }
        CompletableFuture<T> f;
        try {
            f = op.apply(s);
        } catch (RuntimeException e) {
            f = CompletableFuture.failedFuture(e);
        }
        return f.exceptionallyCompose(e -> CompletableFuture.failedFuture(translate(e)));
    }

    /** 协议库的异常 → 平台错误码（和 808 指令一致：不在线、超时、拒绝）。 */
    static RuntimeException translate(Throwable e) {
        Throwable cause = e instanceof CompletionException && e.getCause() != null ? e.getCause() : e;
        if (cause instanceof Gb28181Exception g) {
            return switch (g.kind()) {
                case OFFLINE, STOPPED -> new BizException(CommonError.DEVICE_OFFLINE);
                case TIMEOUT -> new BizException(CommonError.COMMAND_TIMEOUT);
                case REJECTED -> BizException.i18n(CommonError.COMMAND_REJECTED, "access.gb28181.rejected", g.status());
                case BAD_RESPONSE -> BizException.i18n(CommonError.COMMAND_REJECTED, "access.gb28181.badResponse");
            };
        }
        return cause instanceof RuntimeException r ? r : new CompletionException(cause);
    }

    // ======================= SessionSource =======================

    @Override
    public Optional<DeviceSession> find(String terminalId) {
        Gb28181SipServer s = server;
        return s == null ? Optional.empty() : Optional.ofNullable(s.device(terminalId)).map(this::view);
    }

    @Override
    public Collection<DeviceSession> all() {
        Gb28181SipServer s = server;
        return s == null ? List.of() : s.devices().stream().map(this::view).toList();
    }

    @Override
    public int count() {
        Gb28181SipServer s = server;
        return s == null ? 0 : s.devices().size();
    }

    @Override
    public boolean disconnect(String terminalId, String reason) {
        Gb28181SipServer s = server;
        if (s == null || s.device(terminalId) == null) {
            return false;
        }
        log.info("平台主动让国标设备下线 {}：{}", terminalId, reason);
        return s.kick(terminalId, reason);
    }

    DeviceSession view(SipDevice d) {
        return new DeviceSession(d.deviceId(), Protocol.GB28181, d.version().year(), nodeId, address(d.remote()),
                Instant.ofEpochMilli(d.registeredAt()), Instant.ofEpochMilli(d.lastKeepaliveAt()));
    }

    private static String address(InetSocketAddress a) {
        return a == null ? null : (a.getAddress() != null ? a.getAddress().getHostAddress() : a.getHostString())
                + ":" + a.getPort();
    }

    // ======================= 设备事件 =======================

    private DeviceRef ref(String deviceId) {
        return resolver.resolve(PROTOCOL, deviceId);
    }

    private final class Listener implements Gb28181Listener {

        @Override
        public void onRegistered(SipDevice device, boolean first) {
            Instant now = clock.instant();
            DeviceRef ref = ref(device.deviceId());
            if (first) {
                metrics.sessionOpened(PROTOCOL);
                bus.publish(new HubEvent.DeviceConnected(ref, view(device), now));
            }
            int expires = (int) Math.max(0, (device.expiresAt() - clock.millis()) / 1000);
            bus.publish(new HubEvent.GbDeviceReported(ref, new GbReport.Registered(first, address(device.remote()),
                    device.transport().name(), device.version().year(), device.userAgent(), device.authAlgorithm(),
                    expires), now));
            if (first) {
                afterOnline(device.deviceId());
            }
        }

        @Override
        public void onUnregistered(SipDevice device, String reason) {
            metrics.sessionClosed(PROTOCOL);
            bus.publish(new HubEvent.DeviceDisconnected(ref(device.deviceId()), Protocol.GB28181, reason(reason),
                    clock.instant()));
        }

        @Override
        public void onCatalog(SipDevice device, Catalog catalog) {
            List<GbChannelInfo> channels = catalog.items.stream().map(Gb28181AccessServer::channel).toList();
            bus.publish(new HubEvent.GbDeviceReported(ref(device.deviceId()),
                    new GbReport.CatalogReceived(catalog.sumNum, channels), clock.instant()));
        }

        @Override
        public void onDeviceInfo(SipDevice device, DeviceInfo info) {
            if (!info.ok()) {
                return;
            }
            bus.publish(new HubEvent.GbDeviceReported(ref(device.deviceId()), new GbReport.DeviceInfoReceived(
                    info.deviceName, info.manufacturer, info.model, info.firmware, info.channel), clock.instant()));
        }

        @Override
        public void onMobilePosition(SipDevice device, MobilePosition p) {
            if (p.longitude == 0 && p.latitude == 0) {
                return;
            }
            Instant now = clock.instant();
            Instant gpsTime = p.time == null ? now : p.time.atZone(protocolZone).toInstant();
            Position position = Position.builder()
                    .lng(p.longitude)
                    .lat(p.latitude)
                    .speed(p.speed == null ? 0 : p.speed)
                    .direction(p.direction == null ? 0 : (int) Math.round(p.direction) % 360)
                    .altitude(p.altitude == null ? 0 : (int) Math.round(p.altitude))
                    .gpsTime(gpsTime)
                    // 状态位 bit1：已定位
                    .statusFlags(0b10)
                    .extras(p.deviceId != null && !p.deviceId.equals(device.deviceId())
                            ? Map.of("gbChannelId", p.deviceId) : Map.of())
                    .build();
            bus.publish(new HubEvent.LocationReported(ref(device.deviceId()), position, false, now));
        }

        @Override
        public void onBye(SipDevice device, InviteSession session) {
            bus.publish(new HubEvent.GbDeviceReported(ref(device.deviceId()),
                    new GbReport.InviteEnded(session.channelId(), session.callId()), clock.instant()));
        }
    }

    /** 上线后：查目录、设备信息，订阅移动位置。失败只记日志，设备能正常用，页面上可以手动刷新。 */
    private void afterOnline(String deviceId) {
        Gb28181SipServer s = server;
        if (s == null) {
            return;
        }
        s.queryCatalog(deviceId).whenComplete((c, e) -> {
            if (e != null) {
                log.info("国标设备 {} 查目录失败：{}", deviceId, translate(e).getMessage());
            }
        });
        s.queryDeviceInfo(deviceId).whenComplete((i, e) -> {
            if (e != null) {
                log.debug("国标设备 {} 查设备信息失败：{}", deviceId, translate(e).getMessage());
            }
        });
        int interval = settings.get().positionInterval();
        if (interval > 0) {
            s.subscribeMobilePosition(deviceId, interval, config.getPositionExpires()).whenComplete((v, e) -> {
                if (e != null) {
                    // 不少固定摄像机不支持位置订阅，正常现象
                    log.debug("国标设备 {} 订阅移动位置失败：{}", deviceId, translate(e).getMessage());
                }
            });
        }
    }

    static GbChannelInfo channel(CatalogItem i) {
        return new GbChannelInfo(i.deviceId, i.name, i.manufacturer, i.model, i.parentId, i.civilCode, i.address,
                i.online(), i.ptzType, i.longitude, i.latitude, i.typeCode(), i.parental != null && i.parental == 1,
                i.fields);
    }

    /** 协议库的下线原因（中文常量）→ 当前语言。 */
    static String reason(String libraryReason) {
        String key = switch (libraryReason) {
            case "心跳超时" -> "access.gb28181.offline.keepalive";
            case "注册过期" -> "access.gb28181.offline.expired";
            case "设备注销" -> "access.gb28181.offline.unregister";
            case "连接断开" -> "access.gb28181.offline.disconnected";
            case "SIP 服务停止" -> "access.gb28181.offline.stopped";
            default -> null;
        };
        return key == null ? libraryReason : Messages.get(key);
    }

    // ======================= 原始报文 =======================

    private final class Tap implements SipTap {
        @Override
        public void onMessage(boolean inbound, String deviceId, Transport transport, InetSocketAddress remote,
                              SipMessage message, byte[] wire) {
            Direction direction = inbound ? Direction.UP : Direction.DOWN;
            metrics.message(PROTOCOL, direction);
            // 消息 ID 一栏：应答放状态码，请求放 -1（SIP 是文本，页面直接显示起始行）
            int id = message instanceof SipResponse r ? r.status() : -1;
            rawLog.record(deviceId, direction, Protocol.GB28181, id, wire, null);
        }

        @Override
        public void onMalformed(Transport transport, InetSocketAddress remote, byte[] wire, String problem) {
            // 解析不了就不知道是哪台设备，只记日志（协议库已限流记录）
        }
    }
}

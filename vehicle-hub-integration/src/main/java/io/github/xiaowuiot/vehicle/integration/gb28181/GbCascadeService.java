package io.github.xiaowuiot.vehicle.integration.gb28181;

import io.github.xiaowuiot.protocol.gb28181.cascade.CascadeAnswer;
import io.github.xiaowuiot.protocol.gb28181.cascade.CascadeHandler;
import io.github.xiaowuiot.protocol.gb28181.cascade.CascadeInvite;
import io.github.xiaowuiot.protocol.gb28181.cascade.CascadeRejection;
import io.github.xiaowuiot.protocol.gb28181.cascade.CatalogEntry;
import io.github.xiaowuiot.protocol.gb28181.cascade.Gb28181CascadeClient;
import io.github.xiaowuiot.protocol.gb28181.cascade.PositionEntry;
import io.github.xiaowuiot.protocol.gb28181.cascade.Upstream;
import io.github.xiaowuiot.protocol.gb28181.cascade.UpstreamStatus;
import io.github.xiaowuiot.protocol.gb28181.manscdp.MansMessage;
import io.github.xiaowuiot.protocol.gb28181.sdp.MediaTransport;
import io.github.xiaowuiot.protocol.gb28181.sip.SipMessage;
import io.github.xiaowuiot.protocol.gb28181.sip.Transport;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.common.ErrorCode;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.core.video.CascadeMedia;
import io.github.xiaowuiot.vehicle.integration.IntegrationProperties;
import lombok.extern.slf4j.Slf4j;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * 国标级联的运行时：一个 {@link Gb28181CascadeClient}（本地 SIP 端口）管全部启用的上级。
 * <ul>
 *   <li>目录：{@link GbCascadeCatalog} 按上级配置生成，客户端分包发；</li>
 *   <li>点播：通道编码 → 车辆、通道号 → {@link CascadeMedia} 让终端开流、ZLMediaKit 推 PS/RTP；上级 BYE 停推；
 *       这边流断了给上级发 BYE；</li>
 *   <li>位置：订阅总线上的 808 位置，每辆车留最新一条，到了订阅间隔由客户端取走发 NOTIFY。</li>
 * </ul>
 * 没有启用的上级时客户端不启动、不占端口、不订阅总线。改了配置调 {@link #reload}。
 * 原始 SIP 报文按上级在内存里各留最近 {@value #RECENT_SIP} 条，页面上排查对接问题用。
 */
@Slf4j
public class GbCascadeService implements AutoCloseable {

    static final int RECENT_SIP = 100;
    private static final int SIP_TEXT_LIMIT = 8 * 1024;

    /**
     * 一路级联点播。
     *
     * @param sendId 媒体的发送端标识
     */
    public record Play(String callId, long upstreamId, String channelCode, long vehicleId, String plateNo,
                       int channel, String transport, String sendId, Instant since) {
    }

    /** 页面上的一条 SIP 报文 */
    public record SipLine(Instant at, boolean inbound, String remote, String firstLine, String text) {
    }

    /** 级联服务的状态 */
    public record ServiceStatus(boolean running, String host, int port, String startError) {
    }

    private final Supplier<List<CascadeConfig>> configs;
    private final GbCascadeCatalog catalog;
    private final Supplier<CascadeMedia> media;
    private final EventBus bus;
    private final IntegrationProperties.Gb28181Cascade props;
    private final String host;
    private final Clock clock;
    private final Executor executor;

    private final Map<Long, CascadeConfig> active = new ConcurrentHashMap<>();
    private final Map<String, Play> plays = new ConcurrentHashMap<>();
    private final Map<Long, Position> latest = new ConcurrentHashMap<>();
    private final Map<String, Deque<SipLine>> sip = new ConcurrentHashMap<>();
    private final Object lock = new Object();
    private volatile Gb28181CascadeClient client;
    private volatile EventBus.Subscription subscription;
    private volatile String startError;

    /**
     * @param configs  现在启用的上级（每次 reload 现查）
     * @param host     Via、Contact 里写的本平台地址
     * @param executor 生成目录、等推流在这里做（虚拟线程）
     */
    public GbCascadeService(Supplier<List<CascadeConfig>> configs, GbCascadeCatalog catalog,
                            Supplier<CascadeMedia> media, EventBus bus, IntegrationProperties.Gb28181Cascade props,
                            String host, Clock clock, Executor executor) {
        this.configs = configs;
        this.catalog = catalog;
        this.media = media;
        this.bus = bus;
        this.props = props;
        this.host = host;
        this.clock = clock;
        this.executor = executor;
    }

    // ======================= 生命周期 =======================

    /** 按数据库里启用的上级同步：没有了的注销，新的注册，改了连接参数的重新注册。 */
    public void reload() {
        synchronized (lock) {
            List<CascadeConfig> list = props.isEnabled() ? configs.get() : List.of();
            if (list.isEmpty()) {
                stopClient();
                active.clear();
                return;
            }
            Gb28181CascadeClient c = ensureClient();
            if (c == null) {
                return;
            }
            Map<Long, CascadeConfig> next = new HashMap<>();
            list.forEach(cfg -> next.put(cfg.id(), cfg));
            for (Long id : List.copyOf(active.keySet())) {
                if (!next.containsKey(id)) {
                    active.remove(id);
                    c.remove(String.valueOf(id));
                    sip.remove(String.valueOf(id));
                }
            }
            for (CascadeConfig cfg : list) {
                try {
                    c.put(upstream(cfg));
                    active.put(cfg.id(), cfg);
                } catch (IllegalArgumentException e) {
                    log.warn("国标级联：上级 {} 配置不正确：{}", cfg.name(), e.getMessage());
                }
            }
        }
    }

    private Gb28181CascadeClient ensureClient() {
        if (client != null) {
            return client;
        }
        Gb28181CascadeClient c = Gb28181CascadeClient.builder()
                .host(host)
                .bindAddress(props.getBindAddress() == null || props.getBindAddress().isBlank() ? null
                        : props.getBindAddress().trim())
                .port(props.getPort())
                .userAgent(props.getUserAgent())
                .inviteTimeoutSeconds((int) Math.max(1, props.getInviteTimeout().toSeconds()))
                .minPositionInterval(props.getMinPositionInterval())
                .handler(new Handler())
                .tap((inbound, key, transport, remote, message, wire) -> record(key, inbound, remote, message, wire))
                .clock(clock)
                .build();
        try {
            c.start();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (RuntimeException e) {
            startError = e.getMessage();
            log.error("国标级联启动失败（本地端口 {}）", props.getPort(), e);
            return null;
        }
        startError = null;
        client = c;
        subscription = bus.subscribe(EventBus.Spec.of("gb28181-cascade", EventType.LOCATION)
                .overflow(EventBus.Overflow.DROP_OLDEST).capacity(16_384), this::onEvent);
        return c;
    }

    private void stopClient() {
        EventBus.Subscription s = subscription;
        subscription = null;
        if (s != null) {
            s.close(Duration.ofSeconds(2));
        }
        Gb28181CascadeClient c = client;
        client = null;
        if (c != null) {
            c.stop();
        }
        latest.clear();
    }

    @Override
    public void close() {
        synchronized (lock) {
            stopClient();
            active.clear();
        }
    }

    static Upstream upstream(CascadeConfig c) {
        return Upstream.builder(c.key())
                .server(c.serverId(), c.serverHost(), c.serverPort())
                .serverDomain(c.serverDomain())
                .transport(Transport.of(c.transport()))
                .local(c.localId(), c.password())
                .expires(c.expires())
                .keepalive(c.keepaliveInterval(), c.keepaliveMaxMisses())
                .catalogPerPacket(c.catalogPerPacket())
                .deviceInfo(c.rootName() != null ? c.rootName() : "vehicle-hub", "vehicle-hub", "vehicle-hub", "1.0")
                .build();
    }

    // ======================= 位置 =======================

    void onEvent(HubEvent event) {
        if (event instanceof HubEvent.LocationReported l && !l.replay() && l.device().vehicleId() != null
                && l.position().located()) {
            latest.merge(l.device().vehicleId(), l.position(),
                    (old, now) -> old.gpsTime() != null && now.gpsTime() != null && now.gpsTime().isBefore(old.gpsTime())
                            ? old : now);
        }
    }

    // ======================= 查询 =======================

    public ServiceStatus status() {
        Gb28181CascadeClient c = client;
        return new ServiceStatus(c != null && c.running(), c != null ? c.host() : host,
                c != null ? c.getPort() : props.getPort(), startError);
    }

    /** 一个上级的注册状态；没启用或客户端没启动为空 */
    public Optional<UpstreamStatus> runtime(long id) {
        Gb28181CascadeClient c = client;
        return c == null ? Optional.empty() : Optional.ofNullable(c.status(String.valueOf(id)));
    }

    public List<Play> plays(long upstreamId) {
        return plays.values().stream().filter(p -> p.upstreamId() == upstreamId)
                .sorted(Comparator.comparing(Play::since)).toList();
    }

    public List<SipLine> sipLines(long upstreamId) {
        Deque<SipLine> d = sip.get(String.valueOf(upstreamId));
        if (d == null) {
            return List.of();
        }
        synchronized (d) {
            return List.copyOf(d);
        }
    }

    /** 目录预览：按现在的配置生成的目录（会给新车分配编码） */
    public List<CatalogEntry> preview(CascadeConfig c) {
        return catalog.build(c, latest);
    }

    /** 本平台挂断一路级联点播（页面上手动结束） */
    public boolean hangUp(String callId) {
        Gb28181CascadeClient c = client;
        return c != null && c.bye(callId, "本平台挂断");
    }

    private void record(String key, boolean inbound, InetSocketAddress remote, SipMessage msg, byte[] wire) {
        if (key == null) {
            return;
        }
        String text = new String(wire, 0, Math.min(wire.length, SIP_TEXT_LIMIT), StandardCharsets.UTF_8);
        String first = msg.startLine();
        Deque<SipLine> d = sip.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (d) {
            d.addLast(new SipLine(clock.instant(), inbound, String.valueOf(remote), first, text));
            while (d.size() > RECENT_SIP) {
                d.removeFirst();
            }
        }
    }

    // ======================= 客户端回调 =======================

    private final class Handler implements CascadeHandler {

        @Override
        public CompletionStage<List<CatalogEntry>> catalog(Upstream upstream, String targetId) {
            CascadeConfig c = active.get(Long.valueOf(upstream.key()));
            if (c == null) {
                return CompletableFuture.completedFuture(List.of());
            }
            return CompletableFuture.supplyAsync(() -> {
                List<CatalogEntry> list = catalog.build(c, latest);
                log.info("国标级联：上级 {} 查目录，{} 项", c.name(), list.size());
                return list;
            }, executor);
        }

        @Override
        public int channelCount(Upstream upstream) {
            CascadeConfig c = active.get(Long.valueOf(upstream.key()));
            return c == null ? 0 : catalog.channelCount(c);
        }

        @Override
        public CompletionStage<CascadeAnswer> invite(Upstream upstream, CascadeInvite invite) {
            CascadeConfig c = active.get(Long.valueOf(upstream.key()));
            if (c == null) {
                return CompletableFuture.failedFuture(new CascadeRejection(CascadeRejection.NOT_FOUND, "上级已停用"));
            }
            if (!"Play".equalsIgnoreCase(invite.sessionName())) {
                return CompletableFuture.failedFuture(new CascadeRejection(CascadeRejection.NOT_ACCEPTABLE_HERE,
                        "暂不支持 " + invite.sessionName()));
            }
            return CompletableFuture.supplyAsync(() -> startPlay(c, invite), executor);
        }

        @Override
        public void onInviteEnded(Upstream upstream, CascadeInvite invite, String reason) {
            Play p = plays.remove(invite.callId());
            if (p != null) {
                media.get().stop(p.sendId());
                log.info("国标级联：上级 {} 结束点播 {}（{} 通道 {}）：{}", upstream.key(), p.channelCode(), p.plateNo(),
                        p.channel(), reason);
            }
        }

        @Override
        public List<PositionEntry> positions(Upstream upstream, String targetId) {
            CascadeConfig c = active.get(Long.valueOf(upstream.key()));
            return c == null ? List.of() : catalog.positions(c, targetId, latest, clock.instant());
        }

        @Override
        public void onStateChanged(Upstream upstream, UpstreamStatus status) {
            log.debug("国标级联：上级 {} 状态 {}", upstream.key(), status);
        }

        @Override
        public void onMessage(Upstream upstream, MansMessage message) {
            log.debug("国标级联：上级 {} 发来 {}，暂不处理", upstream.key(), message);
        }
    }

    /** 点播：编码 → 车辆通道 → 让媒体开始推。在虚拟线程里阻塞等。 */
    CascadeAnswer startPlay(CascadeConfig c, CascadeInvite invite) {
        GbCascadeCatalog.Channel ch = catalog.resolveChannel(c, invite.channelId())
                .orElseThrow(() -> new CascadeRejection(CascadeRejection.NOT_FOUND, "没有这个通道：" + invite.channelId()));
        String ssrc = invite.ssrc() != null && !invite.ssrc().isBlank() ? invite.ssrc().trim()
                : "0" + (100_000_000 + ThreadLocalRandom.current().nextInt(900_000_000));
        CascadeMedia.Transport transport = switch (invite.transport()) {
            case UDP -> CascadeMedia.Transport.UDP;
            case TCP_PASSIVE -> CascadeMedia.Transport.TCP_CONNECT;
            case TCP_ACTIVE -> CascadeMedia.Transport.TCP_LISTEN;
        };
        if (invite.transport() != MediaTransport.TCP_ACTIVE && (invite.mediaIp() == null || invite.mediaPort() <= 0)) {
            throw new CascadeRejection(400, "Bad Request", "SDP 里没有收流地址");
        }
        String owner = c.name() + " / " + ch.code();
        String callId = invite.callId();
        CascadeMedia.SendSession s;
        try {
            s = media.get().start(new CascadeMedia.SendRequest(ch.vehicle().terminalId(), ch.channel(), c.subStream(),
                    invite.mediaIp(), invite.mediaPort(), ssrc, transport, owner), why -> {
                Gb28181CascadeClient cl = client;
                if (cl != null) {
                    cl.bye(callId, why);
                }
            }).join();
        } catch (RuntimeException e) {
            throw rejection(e);
        }
        plays.put(callId, new Play(callId, c.id(), ch.code(), ch.vehicle().vehicleId(), ch.vehicle().plateNo(),
                ch.channel(), transport.name(), s.id(), clock.instant()));
        return new CascadeAnswer(s.localIp(), s.localPort(), ssrc);
    }

    /** 媒体的失败 → SIP 失败应答 */
    static CascadeRejection rejection(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && !(t instanceof BizException) && !(t instanceof CascadeRejection)) {
            t = t.getCause();
        }
        if (t instanceof CascadeRejection r) {
            return r;
        }
        if (t instanceof BizException b) {
            ErrorCode code = b.getError();
            int status;
            if (code == CommonError.DEVICE_OFFLINE || code == CommonError.NOT_FOUND) {
                status = CascadeRejection.TEMPORARILY_UNAVAILABLE;
            } else if (code == CommonError.COMMAND_TIMEOUT || code.code() == 30005) {
                status = CascadeRejection.REQUEST_TIMEOUT;
            } else if (code == CommonError.CONFLICT || code.code() == 30003 || code.code() == 30004) {
                status = CascadeRejection.BUSY_HERE;
            } else if (code == CommonError.UNAVAILABLE) {
                status = 503;
            } else {
                status = CascadeRejection.SERVER_ERROR;
            }
            return new CascadeRejection(status, b.getMessage());
        }
        return new CascadeRejection(CascadeRejection.SERVER_ERROR, t.getMessage());
    }

    /** 测试用 */
    Map<Long, Position> latest() {
        return latest;
    }

    List<Play> allPlays() {
        return new ArrayList<>(plays.values());
    }
}

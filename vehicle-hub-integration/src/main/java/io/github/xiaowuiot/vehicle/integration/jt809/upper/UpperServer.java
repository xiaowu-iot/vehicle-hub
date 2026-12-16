package io.github.xiaowuiot.vehicle.integration.jt809.upper;

import io.github.xiaowuiot.protocol.codec.proxy.ProxyProtocol;
import io.github.xiaowuiot.protocol.codec.proxy.RealAddress;
import io.github.xiaowuiot.protocol.jt809.Jt809Config;
import io.github.xiaowuiot.protocol.jt809.Jt809Message;
import io.github.xiaowuiot.protocol.jt809.body.ExgMsg;
import io.github.xiaowuiot.protocol.jt809.body.LinkBodies;
import io.github.xiaowuiot.protocol.jt809.body.VehicleBodies;
import io.github.xiaowuiot.protocol.jt809.codec.Jt809Codecs;
import io.github.xiaowuiot.vehicle.integration.jt809.codec.Jt809Ext;
import io.github.xiaowuiot.vehicle.integration.jt809.codec.MultiPlatformCodec;
import io.github.xiaowuiot.vehicle.integration.support.Backoff;
import io.github.xiaowuiot.vehicle.integration.support.OutboundGuard;
import io.netty.bootstrap.Bootstrap;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.handler.timeout.IdleState;
import io.netty.handler.timeout.IdleStateEvent;
import io.netty.handler.timeout.IdleStateHandler;
import io.netty.util.AttributeKey;
import lombok.extern.slf4j.Slf4j;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * 809 上级平台端：一个端口接多个下级平台（按接入码区分，各自的口令、加密参数、IP 白名单）。
 * <pre>
 * 下级 ──主链路──▶ 本平台（7813）：登录 0x1001 校验接入码 / 用户名 / 口令 / IP → 0x1002 带校验码
 * 本平台 ──从链路──▶ 下级报的地址：0x9001 带校验码，之后 0x9005 保持；断了按退避重连（主链路还在时）
 * </pre>
 * 在协议库 {@code Jt809UpperPlatform}（单下级、给测试用）的基础上扩展成多下级、带鉴权和从链路重连的正式版本。
 * 业务消息交给 {@link Callbacks}，下发经 {@link #sendDown}。
 */
@Slf4j
public final class UpperServer {

    /**
     * 一个下级平台的接入参数。
     *
     * @param ipWhitelist    允许的来源 IP（精确 IP 或 IPv4 CIDR），空表示不限
     * @param downLinkHost   连下级从链路时用的地址，空表示用下级登录时报的
     * @param configVersion  台账记录的版本号，改了配置就踢掉旧连接
     */
    public record Subordinate(long id, String name, long accessCode, long userId, String password, Jt809Config config,
                              List<String> ipWhitelist, String downLinkHost, long configVersion) {
    }

    public interface Callbacks {
        /** 按接入码找启用的下级平台，找不到返回 null。在 IO 线程里调用，实现要走内存。 */
        Subordinate find(long accessCode);

        /** 下级报上来的定位（实时或补报）。 */
        void onLocation(Subordinate sub, String plate, int color, ExgMsg.GnssData gnss, boolean history);

        /** 其他业务消息：车辆注册、查岗应答、督办应答、报警、拍照应答、静态信息、链路通知…… */
        void onMessage(Subordinate sub, Jt809Message message);

        default void onSession(Subordinate sub, boolean online) {
        }
    }

    /**
     * 一个下级平台的连接状态。
     *
     * @param locations 收到的定位点数（实时 + 补报）
     */
    public record SessionStatus(long subordinateId, String name, long accessCode, String remoteAddress,
                                boolean downLinkConnected, Instant loggedInAt, Instant lastActiveAt, long locations,
                                long messages) {
    }

    private static final AttributeKey<Session> SESSION = AttributeKey.valueOf("vh.jt809.upperSession");
    private static final SecureRandom RANDOM = new SecureRandom();

    /** 口令定长比较：主链路端口对外开放，逐字节比较的耗时差会泄露口令。 */
    static boolean passwordMatches(String expected, String actual) {
        byte[] a = expected.getBytes(StandardCharsets.UTF_8);
        byte[] b = (actual == null ? "" : actual.trim()).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(a, b);
    }

    private final int port;
    private final String bindAddress;
    private final EventLoopGroup group;
    private final Callbacks callbacks;
    private final Clock clock;
    private final Duration linkTestInterval;
    private final Duration idleTimeout;
    private final OutboundGuard outbound;
    /** 前面有负载均衡做 TLS 卸载时的 PROXY 协议设置，null 表示关闭 */
    private final ProxyProtocol proxyProtocol;
    private final AtomicLong serial = new AtomicLong();
    private final Map<Long, Session> sessions = new ConcurrentHashMap<>();
    private Channel server;

    public UpperServer(int port, String bindAddress, EventLoopGroup group, Callbacks callbacks, Clock clock,
                       Duration linkTestInterval, Duration idleTimeout, OutboundGuard outbound,
                       ProxyProtocol proxyProtocol) {
        this.proxyProtocol = proxyProtocol;
        this.port = port;
        this.bindAddress = bindAddress;
        this.group = group;
        this.callbacks = callbacks;
        this.clock = clock;
        this.linkTestInterval = linkTestInterval;
        this.idleTimeout = idleTimeout;
        this.outbound = outbound;
    }

    public void start() throws InterruptedException {
        server = new ServerBootstrap().group(group).channel(NioServerSocketChannel.class)
                .childHandler(new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel ch) {
                        ch.pipeline().addLast(new IdleStateHandler(idleTimeout.toSeconds(), 0, 0, TimeUnit.SECONDS));
                        MultiPlatformCodec.addTo(ch.pipeline(), code -> {
                            Subordinate s = callbacks.find(code);
                            return s == null ? null : s.config();
                        });
                        ch.pipeline().addLast(new MainLinkHandler());
                        if (proxyProtocol != null) {
                            // 放在最前面：PROXY 头解析完才往后放行，IP 白名单按下级平台的真实地址判断
                            proxyProtocol.install(ch.pipeline());
                        }
                    }
                })
                .bind(bindAddress == null || bindAddress.isBlank() ? new InetSocketAddress(port)
                        : new InetSocketAddress(bindAddress, port)).sync().channel();
        log.info("809 上级平台已启动，主链路端口 {}{}", port, proxyProtocol == null ? "" : "，" + proxyProtocol.describe());
    }

    public void stop() {
        sessions.values().forEach(s -> s.close(true));
        sessions.clear();
        if (server != null) {
            server.close().awaitUninterruptibly(2, TimeUnit.SECONDS);
        }
    }

    /** 经从链路下发；下级不在线或从链路没建立返回 false。 */
    public boolean sendDown(long accessCode, int msgId, LinkBodies.Body body) {
        Session s = sessions.get(accessCode);
        if (s == null || !s.downOk) {
            return false;
        }
        Channel ch = s.downLink;
        if (ch == null || !ch.isActive()) {
            return false;
        }
        ch.writeAndFlush(message(msgId, body));
        return true;
    }

    public Collection<SessionStatus> sessions() {
        return sessions.values().stream().map(Session::status).toList();
    }

    /** 台账改了（停用、改口令）：断开这个下级，让它用新配置重新登录。 */
    public void kick(long accessCode) {
        Session s = sessions.remove(accessCode);
        if (s != null) {
            s.close(true);
        }
    }

    private Jt809Message message(int msgId, LinkBodies.Body body) {
        return new Jt809Message(msgId, serial.incrementAndGet() & 0xFFFFFFFFL, body);
    }

    // ======================= 会话 =======================

    private final class Session {
        final Subordinate sub;
        final Channel mainLink;
        final long verifyCode;
        final String downHost;
        final int downPort;
        final Instant loggedInAt = clock.instant();
        final LongAdder locations = new LongAdder();
        final LongAdder messages = new LongAdder();
        final AtomicInteger downAttempts = new AtomicInteger();
        final Backoff backoff = Backoff.exponential(Duration.ofSeconds(3), Duration.ofSeconds(60));
        volatile Instant lastActiveAt = loggedInAt;
        volatile Channel downLink;
        volatile boolean downOk;
        volatile boolean closed;

        Session(Subordinate sub, Channel mainLink, long verifyCode, String downHost, int downPort) {
            this.sub = sub;
            this.mainLink = mainLink;
            this.verifyCode = verifyCode;
            this.downHost = downHost;
            this.downPort = downPort;
        }

        void connectDown() {
            if (closed || !mainLink.isActive()) {
                return;
            }
            // 从链路地址是下级自己报的，要过出站检查；但就是它连主链路用的那个 IP 时不算越权（连回对方而已）
            InetAddress peer = RealAddress.of(mainLink) instanceof InetSocketAddress r ? r.getAddress() : null;
            outbound.resolveAsync(downHost, downPort, a -> a.equals(peer)).whenComplete((address, e) -> {
                if (e != null) {
                    log.warn("809 下级 {} 从链路地址 {} 不可用：{}", sub.name(), downHost, OutboundGuard.describe(e));
                    downLinkFailed();
                } else {
                    connectDownTo(address);
                }
            });
        }

        private void downLinkFailed() {
            // 告诉下级从链路连不上（0x9007，错误代码 0：无法连接下级平台指定的服务 IP 与端口）
            if (mainLink.isActive()) {
                mainLink.writeAndFlush(message(Jt809Ext.DOWN_DISCONNECT_INFORM, new Jt809Ext.Code(0)));
            }
            reconnectDown();
        }

        private void connectDownTo(InetSocketAddress address) {
            if (closed || !mainLink.isActive()) {
                return;
            }
            new Bootstrap().group(group).channel(NioSocketChannel.class)
                    .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 10_000)
                    .handler(new ChannelInitializer<SocketChannel>() {
                        @Override
                        protected void initChannel(SocketChannel ch) {
                            ch.pipeline().addLast(new IdleStateHandler(0, linkTestInterval.toSeconds(), 0, TimeUnit.SECONDS));
                            Jt809Codecs.addTo(ch.pipeline(), sub.config());
                            ch.pipeline().addLast(new DownLinkHandler(Session.this));
                        }
                    }).connect(address).addListener((ChannelFuture f) -> {
                        if (!f.isSuccess()) {
                            log.warn("809 下级 {} 从链路 {}:{} 连接失败：{}", sub.name(), downHost, downPort,
                                    f.cause().getMessage());
                            downLinkFailed();
                        }
                    });
        }

        void reconnectDown() {
            if (!closed && mainLink.isActive()) {
                group.schedule(this::connectDown, backoff.delay(downAttempts.incrementAndGet()).toMillis(),
                        TimeUnit.MILLISECONDS);
            }
        }

        void close(boolean notify) {
            closed = true;
            Channel down = downLink;
            if (down != null && down.isActive()) {
                if (notify) {
                    // 从链路注销（0x9003 带校验码）后再断开，下级知道这是正常下线
                    down.writeAndFlush(message(Jt809Ext.DOWN_DISCONNECT_REQ, new LinkBodies.DownConnectReq(verifyCode)))
                            .addListener(ChannelFutureListener.CLOSE);
                } else {
                    down.close();
                }
            }
            if (mainLink.isActive()) {
                mainLink.close();
            }
        }

        SessionStatus status() {
            return new SessionStatus(sub.id(), sub.name(), sub.accessCode(), String.valueOf(RealAddress.of(mainLink)),
                    downOk, loggedInAt, lastActiveAt, locations.sum(), messages.sum());
        }
    }

    // ======================= 主链路 =======================

    private final class MainLinkHandler extends SimpleChannelInboundHandler<Jt809Message> {

        @Override
        protected void channelRead0(ChannelHandlerContext ctx, Jt809Message msg) {
            if (msg.getMsgId() == -1) {
                // 解码器认不出接入码：回「接入码不正确」再断开
                ctx.writeAndFlush(message(Jt809Message.UP_CONNECT_RSP,
                        new LinkBodies.ConnectRsp(LinkBodies.ConnectRsp.BAD_ACCESS_CODE, 0))).addListener(ChannelFutureListener.CLOSE);
                return;
            }
            Session s = ctx.channel().attr(SESSION).get();
            if (msg.getMsgId() == Jt809Message.UP_CONNECT_REQ) {
                login(ctx, msg);
                return;
            }
            if (s == null) {
                log.warn("809 连接 {} 没有登录就发 {}，断开", RealAddress.of(ctx.channel()), msg);
                ctx.close();
                return;
            }
            s.lastActiveAt = clock.instant();
            switch (msg.getMsgId()) {
                case Jt809Message.UP_LINKTEST_REQ -> ctx.writeAndFlush(message(Jt809Message.UP_LINKTEST_RSP, null));
                case Jt809Message.UP_DISCONNECT_REQ -> {
                    log.info("809 下级 {} 注销", s.sub.name());
                    ctx.writeAndFlush(message(Jt809Message.UP_DISCONNECT_RSP, null)).addListener(f -> s.close(true));
                }
                case Jt809Message.UP_EXG_MSG -> onExg(s, msg);
                default -> {
                    s.messages.increment();
                    callbacks.onMessage(s.sub, msg);
                }
            }
        }

        private void onExg(Session s, Jt809Message msg) {
            if (!(msg.getBody() instanceof ExgMsg m)) {
                return;
            }
            String plate = m.getPlate() == null ? "" : m.getPlate().trim();
            switch (m.getSubType()) {
                case ExgMsg.REAL_LOCATION -> {
                    s.locations.increment();
                    callbacks.onLocation(s.sub, plate, m.getPlateColor(), m.getData(), false);
                }
                case ExgMsg.HISTORY_LOCATION -> {
                    VehicleBodies.HistoryLocations h = m.getData();
                    s.locations.add(h.list.size());
                    h.list.forEach(g -> callbacks.onLocation(s.sub, plate, m.getPlateColor(), g, true));
                }
                default -> {
                    s.messages.increment();
                    callbacks.onMessage(s.sub, msg);
                }
            }
        }

        private void login(ChannelHandlerContext ctx, Jt809Message msg) {
            Subordinate sub = callbacks.find(msg.getAccessCode());
            LinkBodies.ConnectReq req = msg.getBody();
            InetSocketAddress remote = (InetSocketAddress) RealAddress.of(ctx.channel());
            int result;
            if (sub == null) {
                result = LinkBodies.ConnectRsp.BAD_ACCESS_CODE;
            } else if (!allowed(sub.ipWhitelist(), remote.getAddress())) {
                result = LinkBodies.ConnectRsp.BAD_IP;
            } else if (req.userId != sub.userId()) {
                result = LinkBodies.ConnectRsp.NOT_REGISTERED;
            } else if (!passwordMatches(sub.password(), req.password)) {
                result = LinkBodies.ConnectRsp.BAD_PASSWORD;
            } else {
                result = LinkBodies.ConnectRsp.SUCCESS;
            }
            // 校验码是下级验证从链路来源的凭据，要不可预测
            long verifyCode = result == 0 ? RANDOM.nextLong(1, 0xFFFFFFFFL) : 0;
            log.info("809 下级登录：接入码 {}，来自 {}，结果 {}", msg.getAccessCode(), remote, result);
            ChannelFuture f = ctx.writeAndFlush(message(Jt809Message.UP_CONNECT_RSP, new LinkBodies.ConnectRsp(result, verifyCode)));
            if (result != 0) {
                f.addListener(ChannelFutureListener.CLOSE);
                return;
            }
            String host = sub.downLinkHost() != null && !sub.downLinkHost().isBlank() ? sub.downLinkHost().trim()
                    : req.downLinkIp == null || req.downLinkIp.isBlank() ? remote.getHostString() : req.downLinkIp.trim();
            Session session = new Session(sub, ctx.channel(), verifyCode, host, req.downLinkPort);
            ctx.channel().attr(SESSION).set(session);
            Session old = sessions.put(sub.accessCode(), session);
            if (old != null && old.mainLink != ctx.channel()) {
                // 同一个下级重复登录：新连接顶掉旧的
                old.close(false);
            }
            callbacks.onSession(sub, true);
            session.connectDown();
        }

        @Override
        public void userEventTriggered(ChannelHandlerContext ctx, Object evt) {
            if (evt instanceof IdleStateEvent) {
                log.warn("809 连接 {} 长时间没有数据，断开", RealAddress.of(ctx.channel()));
                ctx.close();
                return;
            }
            ctx.fireUserEventTriggered(evt);
        }

        @Override
        public void channelInactive(ChannelHandlerContext ctx) {
            Session s = ctx.channel().attr(SESSION).get();
            if (s != null && sessions.remove(s.sub.accessCode(), s)) {
                s.close(true);
                callbacks.onSession(s.sub, false);
                log.info("809 下级 {} 主链路断开", s.sub.name());
            }
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            log.debug("809 连接 {} 异常", RealAddress.of(ctx.channel()), cause);
            ctx.close();
        }
    }

    // ======================= 从链路 =======================

    private final class DownLinkHandler extends SimpleChannelInboundHandler<Jt809Message> {
        private final Session session;

        DownLinkHandler(Session session) {
            this.session = session;
        }

        @Override
        public void channelActive(ChannelHandlerContext ctx) {
            session.downLink = ctx.channel();
            ctx.writeAndFlush(message(Jt809Message.DOWN_CONNECT_REQ, new LinkBodies.DownConnectReq(session.verifyCode)));
        }

        @Override
        protected void channelRead0(ChannelHandlerContext ctx, Jt809Message msg) {
            switch (msg.getMsgId()) {
                case Jt809Message.DOWN_CONNECT_RSP -> {
                    LinkBodies.DownConnectRsp r = msg.getBody();
                    session.downOk = r.result == 0;
                    if (session.downOk) {
                        session.downAttempts.set(0);
                        log.info("809 下级 {} 从链路已建立", session.sub.name());
                    } else {
                        log.warn("809 下级 {} 拒绝从链路，结果 {}", session.sub.name(), r.result);
                        ctx.close();
                    }
                }
                case Jt809Message.DOWN_LINKTEST_RSP, Jt809Ext.DOWN_DISCONNECT_RSP -> {
                }
                default -> {
                    // 下级经从链路发来的：主链路断开通知 0x1007、关闭链路通知 0x1008
                    session.messages.increment();
                    callbacks.onMessage(session.sub, msg);
                }
            }
        }

        @Override
        public void userEventTriggered(ChannelHandlerContext ctx, Object evt) {
            if (evt instanceof IdleStateEvent e && e.state() == IdleState.WRITER_IDLE && session.downOk) {
                ctx.writeAndFlush(message(Jt809Message.DOWN_LINKTEST_REQ, null));
                return;
            }
            ctx.fireUserEventTriggered(evt);
        }

        @Override
        public void channelInactive(ChannelHandlerContext ctx) {
            if (session.downLink == ctx.channel()) {
                session.downLink = null;
                session.downOk = false;
                session.reconnectDown();
            }
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            ctx.close();
        }
    }

    // ======================= IP 白名单 =======================

    /** 来源 IP 是否在白名单里：精确 IP 或 CIDR（IPv4 / IPv6 都按字节比），白名单为空表示不限。 */
    public static boolean allowed(List<String> whitelist, InetAddress address) {
        if (whitelist == null || whitelist.isEmpty()) {
            return true;
        }
        for (String rule : whitelist) {
            if (matches(rule.trim(), address)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matches(String rule, InetAddress address) {
        try {
            int slash = rule.indexOf('/');
            if (slash < 0) {
                return InetAddress.getByName(rule).equals(address);
            }
            byte[] net = InetAddress.getByName(rule.substring(0, slash)).getAddress();
            byte[] ip = address.getAddress();
            if (net.length != ip.length) {
                return false;
            }
            int bits = Integer.parseInt(rule.substring(slash + 1));
            for (int i = 0; i < net.length && bits > 0; i++, bits -= 8) {
                int mask = bits >= 8 ? 0xFF : (0xFF << (8 - bits)) & 0xFF;
                if ((net[i] & mask) != (ip[i] & mask)) {
                    return false;
                }
            }
            return true;
        } catch (UnknownHostException | NumberFormatException e) {
            return false;
        }
    }
}

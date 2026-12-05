package io.github.xiaowuiot.vehicle.integration.jt809.lower;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.protocol.jt809.Jt809Config;
import io.github.xiaowuiot.protocol.jt809.Jt809Message;
import io.github.xiaowuiot.protocol.jt809.body.ExgMsg;
import io.github.xiaowuiot.protocol.jt809.body.LinkBodies;
import io.github.xiaowuiot.protocol.jt809.body.VehicleBodies;
import io.github.xiaowuiot.protocol.jt809.codec.Jt809Codecs;
import io.github.xiaowuiot.vehicle.integration.jt809.codec.Jt809Ext;
import io.github.xiaowuiot.vehicle.integration.support.Backoff;
import io.github.xiaowuiot.vehicle.integration.support.OutboundGuard;
import io.netty.bootstrap.Bootstrap;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.handler.timeout.IdleStateEvent;
import io.netty.handler.timeout.IdleStateHandler;
import io.netty.util.AttributeKey;
import io.netty.util.concurrent.ScheduledFuture;
import lombok.extern.slf4j.Slf4j;

import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 809 下级平台的一条上报链路（主链路客户端 + 从链路服务端）。
 * <pre>
 *            主链路（我方连上级）：登录 0x1001、保持 0x1005、定位 0x1200、查岗应答 0x1300、报警 0x1400、监管应答 0x1500……
 * 本平台 ─────────────────────────────────────────────▶ 上级平台
 *        ◀─────────────────────────────────────────────
 *            从链路（上级连我方）：0x9001 校验、保持 0x9005、数量通知 0x9101、查岗 0x9300、督办 0x9400、监管 0x9500……
 * </pre>
 * 在协议库 {@code Jt809LowerPlatform} 的逻辑上重写：协议库那个实现把消息分发写死在内部（不认识的子业务只打日志、
 * 主链路发送方法是私有的），没法补缺口清单里的子业务；这里只管链路（登录、保持、重连、校验、断线缓存和补报、对账），
 * 业务消息全部交给 {@link Listener}，发送开放 {@link #send}。编解码、消息体复用协议库。
 * <p>
 * 线程：Netty 回调在 IO 线程里，{@link Listener} 的实现不能阻塞；发送方法线程安全、不阻塞。
 */
@Slf4j
public final class LowerLink {

    /**
     * 链路参数。
     *
     * @param downLinkIp   登录时告诉上级的从链路地址（上级要能连进来）
     * @param downLinkBind 从链路服务端只监听这个地址，空表示所有网卡
     * @param bufferLimit  主链路断开期间最多缓存多少个定位，满了丢最早的
     */
    public record Settings(String name, String upperHost, int upperPort, long userId, String password,
                           String downLinkIp, int downLinkPort, String downLinkBind, int linkTestSeconds,
                           Jt809Config config, int bufferLimit) {
    }

    public interface Listener {
        /** 主链路登录成功，补报开始之前调用（可以先补发车辆注册信息）。 */
        default void onLoggedIn() {
        }

        /** 从链路上的业务消息（链路管理类已经处理掉）。 */
        void onDownlink(Jt809Message message);

        /** 主链路上收到的非链路管理消息（如 0x9007 从链路断开通知、0x9008 上级关闭链路通知）。 */
        default void onMainLinkMessage(Jt809Message message) {
        }
    }

    /**
     * 链路状态。
     *
     * @param sentLocations 实时上报的定位数
     * @param resent        断线后补报的定位数
     * @param dropped       缓存溢出丢弃的定位数
     * @param buffered      当前缓存的定位数
     * @param lastReconcile 最近一次和上级 0x9101 数量通知对账的结果
     */
    public record Status(boolean loggedIn, boolean downLinkConnected, Instant loggedInAt, long sentLocations,
                         long resent, long dropped, int buffered, long reconnects, String lastReconcile,
                         String lastError, Instant lastErrorAt) {
    }

    private record Pending(String plate, int color, ExgMsg.GnssData gnss) {
    }

    private static final AttributeKey<Boolean> DOWN_AUTHED = AttributeKey.valueOf("vh.jt809.downAuthed");
    private static final int RESEND_PER_TICK = 100;
    private static final Duration LOGIN_TIMEOUT = Duration.ofSeconds(30);

    private final Settings settings;
    private final EventLoopGroup group;
    private final Listener listener;
    private final Clock clock;
    private final OutboundGuard outbound;
    private final Backoff backoff = Backoff.exponential(Duration.ofSeconds(3), Duration.ofSeconds(60));

    private final AtomicLong serial = new AtomicLong();
    private final AtomicInteger reconnectAttempts = new AtomicInteger();
    private final LongAdder reconnects = new LongAdder();
    private final LongAdder sentLocations = new LongAdder();
    private final LongAdder resent = new LongAdder();
    private final LongAdder dropped = new LongAdder();
    private final ReentrantLock bufferLock = new ReentrantLock();
    private final ArrayDeque<Pending> buffer = new ArrayDeque<>();
    /** 每秒发出的定位数，和上级的 0x9101 对账用，保留一小时。 */
    private final Map<Long, LongAdder> sentPerSecond = new ConcurrentHashMap<>();

    private volatile Channel mainLink;
    private volatile Channel downServer;
    private volatile Channel downLink;
    private volatile boolean loggedIn;
    private volatile Instant loggedInAt;
    private volatile long verifyCode = -1;
    private volatile boolean stopped;
    private volatile String lastReconcile;
    private volatile String lastError;
    private volatile Instant lastErrorAt;
    private ScheduledFuture<?> linkTest;
    private ScheduledFuture<?> resendTask;

    public LowerLink(Settings settings, EventLoopGroup group, Listener listener, Clock clock, OutboundGuard outbound) {
        this.settings = settings;
        this.group = group;
        this.listener = listener;
        this.clock = clock;
        this.outbound = outbound;
    }

    // ======================= 生命周期 =======================

    /** 启动从链路服务端（端口被占用时抛异常），再连主链路。 */
    public void start() throws InterruptedException {
        InetSocketAddress bind = settings.downLinkBind() == null || settings.downLinkBind().isBlank()
                ? new InetSocketAddress(settings.downLinkPort())
                : new InetSocketAddress(settings.downLinkBind(), settings.downLinkPort());
        downServer = new ServerBootstrap().group(group).channel(NioServerSocketChannel.class)
                .childHandler(new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel ch) {
                        Jt809Codecs.addTo(ch.pipeline(), settings.config());
                        ch.pipeline().addLast(new DownLinkHandler());
                    }
                }).bind(bind).sync().channel();
        log.info("809 链路 {}：从链路服务端已启动，端口 {}", settings.name(), settings.downLinkPort());
        connectMain();
    }

    /** 正常下线：主链路发注销、从链路发关闭通知，上级就知道这不是故障。 */
    public void stop() {
        stopped = true;
        Channel down = downLink;
        if (down != null && down.isActive()) {
            down.writeAndFlush(message(Jt809Ext.UP_CLOSELINK_INFORM, new Jt809Ext.Code(0)))
                    .awaitUninterruptibly(500, TimeUnit.MILLISECONDS);
        }
        Channel main = mainLink;
        if (main != null && main.isActive()) {
            main.writeAndFlush(message(Jt809Message.UP_DISCONNECT_REQ,
                    new LinkBodies.DisconnectReq(settings.userId(), settings.password())))
                    .awaitUninterruptibly(1, TimeUnit.SECONDS);
            main.close();
        }
        if (down != null) {
            down.close();
        }
        if (downServer != null) {
            downServer.close().awaitUninterruptibly(2, TimeUnit.SECONDS);
        }
        cancel(linkTest);
        cancel(resendTask);
    }

    // ======================= 发送 =======================

    /** 实时定位 0x1202。主链路没登录或写不动时进缓存，恢复后用 0x1203 补报。 */
    public boolean sendLocation(String plate, int color, ExgMsg.GnssData gnss) {
        Channel ch = mainLink;
        if (!loggedIn || ch == null || !ch.isActive() || !ch.isWritable()) {
            enqueue(new Pending(plate, color, gnss));
            return false;
        }
        ch.writeAndFlush(message(Jt809Message.UP_EXG_MSG, new ExgMsg(plate, color, ExgMsg.REAL_LOCATION, gnss)));
        sentLocations.increment();
        countSent(1);
        return true;
    }

    /** 历史定位（终端盲区补传的）：不能当实时发，进缓存按 5 个一条 0x1203 补报。 */
    public void sendHistory(String plate, int color, ExgMsg.GnssData gnss) {
        enqueue(new Pending(plate, color, gnss));
        if (loggedIn) {
            startResend();
        }
    }

    /** 主链路发一条消息；没登录或写不动返回 false。 */
    public boolean send(int msgId, LinkBodies.Body body) {
        Channel ch = mainLink;
        if (!loggedIn || ch == null || !ch.isActive() || !ch.isWritable()) {
            return false;
        }
        ch.writeAndFlush(message(msgId, body));
        return true;
    }

    /** 从链路发一条消息（只有链路通知类消息走从链路）。 */
    public boolean sendDown(int msgId, LinkBodies.Body body) {
        Channel ch = downLink;
        if (ch == null || !ch.isActive()) {
            return false;
        }
        ch.writeAndFlush(message(msgId, body));
        return true;
    }

    public boolean loggedIn() {
        return loggedIn;
    }

    public Status status() {
        return new Status(loggedIn, downLink != null && downLink.isActive(), loggedInAt, sentLocations.sum(),
                resent.sum(), dropped.sum(), buffered(), reconnects.sum(), lastReconcile, lastError, lastErrorAt);
    }

    private Jt809Message message(int msgId, LinkBodies.Body body) {
        return new Jt809Message(msgId, serial.incrementAndGet() & 0xFFFFFFFFL, body);
    }

    // ======================= 缓存和补报 =======================

    private void enqueue(Pending p) {
        bufferLock.lock();
        try {
            if (buffer.size() >= Math.max(1, settings.bufferLimit())) {
                // 满了丢最早的：越早的数据上级越不在乎（考核按天算，太久远的补上来也没用）
                buffer.pollFirst();
                dropped.increment();
            }
            buffer.addLast(p);
        } finally {
            bufferLock.unlock();
        }
    }

    private int buffered() {
        bufferLock.lock();
        try {
            return buffer.size();
        } finally {
            bufferLock.unlock();
        }
    }

    private void startResend() {
        bufferLock.lock();
        try {
            if (resendTask == null || resendTask.isDone()) {
                resendTask = group.scheduleAtFixedRate(this::resendTick, 200, 200, TimeUnit.MILLISECONDS);
            }
        } finally {
            bufferLock.unlock();
        }
    }

    /** 补报限速：链路一恢复就把几千条一口气发出去，上级可能直接断开连接。 */
    private void resendTick() {
        if (!loggedIn) {
            return;
        }
        List<Pending> batch = new ArrayList<>(RESEND_PER_TICK);
        bufferLock.lock();
        try {
            while (batch.size() < RESEND_PER_TICK && !buffer.isEmpty()) {
                batch.add(buffer.pollFirst());
            }
            if (batch.isEmpty()) {
                cancel(resendTask);
                log.info("809 链路 {} 补报完成，累计补报 {} 个定位", settings.name(), resent.sum());
                return;
            }
        } finally {
            bufferLock.unlock();
        }
        // 0x1203 里的点必须是同一辆车的，按车分组，5 个一条
        Map<String, List<Pending>> byVehicle = new LinkedHashMap<>();
        for (Pending p : batch) {
            byVehicle.computeIfAbsent(p.plate() + "/" + p.color(), k -> new ArrayList<>()).add(p);
        }
        List<Pending> unsent = new ArrayList<>();
        for (List<Pending> list : byVehicle.values()) {
            for (int i = 0; i < list.size(); i += VehicleBodies.HistoryLocations.MAX) {
                List<Pending> group = list.subList(i, Math.min(list.size(), i + VehicleBodies.HistoryLocations.MAX));
                if (!unsent.isEmpty() || !send(Jt809Message.UP_EXG_MSG, new ExgMsg(group.getFirst().plate(),
                        group.getFirst().color(), ExgMsg.HISTORY_LOCATION,
                        new VehicleBodies.HistoryLocations(group.stream().map(Pending::gnss).toList())))) {
                    unsent.addAll(group);
                    continue;
                }
                resent.add(group.size());
                countSent(group.size());
            }
        }
        if (!unsent.isEmpty()) {
            // 补报途中又断了：没发出去的放回队头，下次登录后再补
            bufferLock.lock();
            try {
                unsent.reversed().forEach(buffer::addFirst);
            } finally {
                bufferLock.unlock();
            }
        }
    }

    private void countSent(int n) {
        long now = clock.instant().getEpochSecond();
        sentPerSecond.computeIfAbsent(now, k -> new LongAdder()).add(n);
        if (sentPerSecond.size() > 7200) {
            sentPerSecond.keySet().removeIf(t -> t < now - 3600);
        }
    }

    /** 上级的 0x9101 数量通知：和自己同一时段发出的比。边界上差几条正常，差得多说明有数据丢了。 */
    private void reconcile(VehicleBodies.TotalRecvBack t) {
        long start = t.startInstant().getEpochSecond();
        long end = t.endInstant().getEpochSecond();
        long ours = sentPerSecond.entrySet().stream().filter(e -> e.getKey() >= start && e.getKey() < end)
                .mapToLong(e -> e.getValue().sum()).sum();
        lastReconcile = Messages.get("jt809.lower.reconcile").formatted(
                t.startUtc.toLocalTime(), t.endUtc.toLocalTime(), t.count, ours, ours - t.count);
        log.info("809 链路 {} 数量对账：{}", settings.name(), lastReconcile);
    }

    // ======================= 主链路 =======================

    private void connectMain() {
        if (stopped) {
            return;
        }
        // 虚拟线程里解析并检查上级地址，再连检查过的 IP（不在 IO 线程上做 DNS，也防 DNS 重绑定）
        outbound.resolveAsync(settings.upperHost(), settings.upperPort()).whenComplete((address, e) -> {
            if (e != null) {
                error(Messages.get("jt809.lower.hostUnavailable", settings.upperHost(), OutboundGuard.describe(e)));
                reconnectLater();
            } else {
                connectMainTo(address);
            }
        });
    }

    private void connectMainTo(InetSocketAddress address) {
        if (stopped) {
            return;
        }
        new Bootstrap().group(group).channel(NioSocketChannel.class)
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 10_000)
                .handler(new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel ch) {
                        // 3 个保持周期都没收到任何数据（包括 0x1006）按断线处理：半开连接上写的定位会白白丢掉
                        ch.pipeline().addLast(new IdleStateHandler(Math.max(30, settings.linkTestSeconds() * 3), 0, 0,
                                TimeUnit.SECONDS));
                        Jt809Codecs.addTo(ch.pipeline(), settings.config());
                        ch.pipeline().addLast(new MainLinkHandler());
                    }
                }).connect(address).addListener((ChannelFuture f) -> {
                    if (!f.isSuccess()) {
                        error(Messages.get("jt809.lower.connectFailed", settings.upperHost(), String.valueOf(settings.upperPort()), f.cause().getMessage()));
                        reconnectLater();
                    }
                });
    }

    private void reconnectLater() {
        if (stopped) {
            return;
        }
        reconnects.increment();
        // 指数退避：口令错、上级故障时不会每几秒冲一次
        long delay = backoff.delay(reconnectAttempts.incrementAndGet()).toMillis();
        group.schedule(this::connectMain, delay, TimeUnit.MILLISECONDS);
    }

    private final class MainLinkHandler extends SimpleChannelInboundHandler<Jt809Message> {

        @Override
        public void channelActive(ChannelHandlerContext ctx) {
            mainLink = ctx.channel();
            ctx.writeAndFlush(message(Jt809Message.UP_CONNECT_REQ, new LinkBodies.ConnectReq(settings.userId(),
                    settings.password(), settings.downLinkIp(), settings.downLinkPort())));
            ctx.executor().schedule(() -> {
                if (!loggedIn && ctx.channel().isActive()) {
                    error(Messages.get("jt809.lower.loginTimeout", String.valueOf(LOGIN_TIMEOUT.toSeconds())));
                    ctx.close();
                }
            }, LOGIN_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        }

        @Override
        protected void channelRead0(ChannelHandlerContext ctx, Jt809Message msg) {
            switch (msg.getMsgId()) {
                case Jt809Message.UP_CONNECT_RSP -> onLogin(ctx, msg.getBody());
                case Jt809Message.UP_LINKTEST_RSP, Jt809Message.UP_DISCONNECT_RSP -> {
                }
                default -> listener.onMainLinkMessage(msg);
            }
        }

        private void onLogin(ChannelHandlerContext ctx, LinkBodies.ConnectRsp r) {
            if (r.result != LinkBodies.ConnectRsp.SUCCESS) {
                error(Messages.get("jt809.lower.loginRejected", loginResult(r.result)));
                ctx.close();
                return;
            }
            verifyCode = r.verifyCode;
            loggedIn = true;
            loggedInAt = clock.instant();
            reconnectAttempts.set(0);
            log.info("809 链路 {} 主链路登录成功", settings.name());
            cancel(linkTest);
            int interval = Math.max(10, settings.linkTestSeconds());
            linkTest = ctx.channel().eventLoop().scheduleAtFixedRate(() -> ctx.writeAndFlush(
                    message(Jt809Message.UP_LINKTEST_REQ, null)), interval, interval, TimeUnit.SECONDS);
            try {
                listener.onLoggedIn();
            } catch (RuntimeException e) {
                log.warn("809 链路 {} 登录回调出错", settings.name(), e);
            }
            if (buffered() > 0) {
                log.info("809 链路 {} 恢复，开始补报 {} 个缓存的定位", settings.name(), buffered());
                startResend();
            }
        }

        @Override
        public void userEventTriggered(ChannelHandlerContext ctx, Object evt) {
            if (evt instanceof IdleStateEvent) {
                error(Messages.get("jt809.lower.mainIdle"));
                ctx.close();
                return;
            }
            ctx.fireUserEventTriggered(evt);
        }

        @Override
        public void channelInactive(ChannelHandlerContext ctx) {
            boolean wasLoggedIn = loggedIn;
            loggedIn = false;
            cancel(linkTest);
            if (wasLoggedIn && !stopped) {
                // 主链路断了，从链路还在的话告诉上级一声（0x1007）
                sendDown(Jt809Ext.UP_DISCONNECT_INFORM, new Jt809Ext.Code(0));
                error(Messages.get("jt809.lower.mainClosed"));
            }
            reconnectLater();
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            error(Messages.get("jt809.lower.mainError", cause.getMessage()));
            ctx.close();
        }
    }

    // ======================= 从链路 =======================

    @ChannelHandler.Sharable
    private final class DownLinkHandler extends SimpleChannelInboundHandler<Jt809Message> {

        @Override
        protected void channelRead0(ChannelHandlerContext ctx, Jt809Message msg) {
            if (msg.getAccessCode() != settings.config().getAccessCode()) {
                log.warn("809 链路 {} 从链路 {} 接入码 {} 不对，断开", settings.name(), ctx.channel().remoteAddress(),
                        msg.getAccessCode());
                ctx.close();
                return;
            }
            boolean authed = Boolean.TRUE.equals(ctx.channel().attr(DOWN_AUTHED).get());
            if (msg.getMsgId() != Jt809Message.DOWN_CONNECT_REQ && !authed) {
                // 从链路端口对外开放，没通过校验码的连接什么都不能做
                log.warn("809 链路 {} 从链路 {} 未登录就发 {}，断开", settings.name(), ctx.channel().remoteAddress(), msg);
                ctx.close();
                return;
            }
            switch (msg.getMsgId()) {
                case Jt809Message.DOWN_CONNECT_REQ -> {
                    LinkBodies.DownConnectReq r = msg.getBody();
                    int result = r.verifyCode == verifyCode ? 0 : 1;
                    ChannelFuture f = ctx.writeAndFlush(message(Jt809Message.DOWN_CONNECT_RSP, new LinkBodies.DownConnectRsp(result)));
                    if (result == 0) {
                        ctx.channel().attr(DOWN_AUTHED).set(true);
                        Channel old = downLink;
                        downLink = ctx.channel();
                        if (old != null && old != ctx.channel()) {
                            old.close();
                        }
                        log.info("809 链路 {} 从链路已建立", settings.name());
                    } else {
                        f.addListener(ChannelFutureListener.CLOSE);
                    }
                }
                case Jt809Message.DOWN_LINKTEST_REQ ->
                        ctx.writeAndFlush(message(Jt809Message.DOWN_LINKTEST_RSP, null));
                case Jt809Ext.DOWN_DISCONNECT_REQ -> {
                    ctx.writeAndFlush(message(Jt809Ext.DOWN_DISCONNECT_RSP, null)).addListener(ChannelFutureListener.CLOSE);
                    log.info("809 链路 {} 上级注销从链路", settings.name());
                }
                case Jt809Message.DOWN_TOTAL_RECV_BACK_MSG -> reconcile(msg.getBody());
                default -> listener.onDownlink(msg);
            }
        }

        @Override
        public void channelInactive(ChannelHandlerContext ctx) {
            if (downLink == ctx.channel()) {
                downLink = null;
                if (!stopped) {
                    error(Messages.get("jt809.lower.slaveClosed"));
                }
            }
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            ctx.close();
        }
    }

    // ======================= 工具 =======================

    private void error(String message) {
        lastError = message;
        lastErrorAt = clock.instant();
        log.warn("809 链路 {}：{}", settings.name(), message);
    }

    private static void cancel(ScheduledFuture<?> f) {
        if (f != null) {
            f.cancel(false);
        }
    }

    static String loginResult(int result) {
        return switch (result) {
            case LinkBodies.ConnectRsp.BAD_IP -> Messages.get("jt809.login.BAD_IP");
            case LinkBodies.ConnectRsp.BAD_ACCESS_CODE -> Messages.get("jt809.login.BAD_ACCESS_CODE");
            case LinkBodies.ConnectRsp.NOT_REGISTERED -> Messages.get("jt809.login.NOT_REGISTERED");
            case LinkBodies.ConnectRsp.BAD_PASSWORD -> Messages.get("jt809.login.BAD_PASSWORD");
            case 5 -> Messages.get("jt809.login.busy");
            default -> Messages.get("jt809.login.other", String.valueOf(result));
        };
    }

    /** 上级时间戳：报警、督办里的 UTC 时间换成 Instant。 */
    static Instant utc(java.time.LocalDateTime utc) {
        return utc.toInstant(ZoneOffset.UTC);
    }

    /** 随机的信息 ID 起点：平台重启后不会和重启前发过的 0x1402 信息 ID 撞上。 */
    static long randomInfoIdStart() {
        return ThreadLocalRandom.current().nextLong(1, 1L << 30);
    }
}

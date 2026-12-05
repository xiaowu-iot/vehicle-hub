package io.github.xiaowuiot.vehicle.integration.forward;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.protocol.jt808.Jt808Header;
import io.github.xiaowuiot.protocol.jt808.Jt808Message;
import io.github.xiaowuiot.protocol.jt808.Jt808Version;
import io.github.xiaowuiot.protocol.jt808.MessageId;
import io.github.xiaowuiot.protocol.jt808.body.Auth;
import io.github.xiaowuiot.protocol.jt808.body.GeneralResponse;
import io.github.xiaowuiot.protocol.jt808.body.Register;
import io.github.xiaowuiot.protocol.jt808.body.RegisterResponse;
import io.github.xiaowuiot.protocol.jt808.codec.Jt808Codecs;
import io.github.xiaowuiot.vehicle.core.command.CommandGateway;
import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.integration.forward.ForwardLinkStatus.State;
import io.github.xiaowuiot.vehicle.integration.support.Backoff;
import io.github.xiaowuiot.vehicle.integration.support.OutboundGuard;
import io.netty.bootstrap.Bootstrap;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.handler.timeout.IdleState;
import io.netty.handler.timeout.IdleStateEvent;
import io.netty.handler.timeout.IdleStateHandler;
import lombok.extern.slf4j.Slf4j;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 代替一台终端连接一个上游 808 平台。
 * <pre>
 * 连接 ─▶ 有鉴权码？─是─▶ 0x0102 鉴权 ──成功──▶ 在线：转发终端上行，补传断线期间缓存的位置（0x0704）
 *            │否             │失败（鉴权码作废）
 *            ▼               ▼
 *        0x0100 注册 ◀───────┘   上游拒绝注册：长时间退避，不反复冲
 * </pre>
 * 上行：终端的原始帧换上本链路自己的流水号原样发出，上游的应答（0x8001）在这里消化，不回给终端。
 * 下行：上游下发的指令经 {@link CommandGateway} 发给终端，终端的应答再用上游的流水号回给上游。
 * <p>
 * 线程：上行在事件总线的分区线程里调用（同一终端有序），只做非阻塞写；Netty 回调在 IO 线程，查库一律转到虚拟线程。
 */
@Slf4j
final class UpstreamLink {

    /** 终端发给我们平台、不该转发给上游的消息：注册鉴权注销由链路自己做，其余是和本平台之间的链路管理。 */
    private static final Set<Integer> SKIP = Set.of(MessageId.REGISTER, MessageId.AUTH, MessageId.LOGOUT,
            MessageId.QUERY_SERVER_TIME, MessageId.TERMINAL_RESEND_REQUEST, MessageId.TERMINAL_RSA_KEY);
    /** 上游发来的、由链路自己消化的消息。0x8800 多媒体应答由本平台回给终端，再转给终端会让它重传。 */
    private static final Set<Integer> SWALLOW = Set.of(MessageId.PLATFORM_RESEND_REQUEST,
            MessageId.SERVER_TIME_RESPONSE, MessageId.MULTIMEDIA_RESPONSE, MessageId.PLATFORM_RSA_KEY);
    private static final Duration LOGIN_TIMEOUT = Duration.ofSeconds(30);

    private final ForwardSpec.Target target;
    private final ForwardSpec.Context ctx;
    private final String terminalId;
    private final Backoff backoff;
    private final AtomicInteger serial = new AtomicInteger();
    private final AtomicInteger reconnects = new AtomicInteger();
    private final ReentrantLock cacheLock = new ReentrantLock();
    private final ArrayDeque<byte[]> cachedLocations = new ArrayDeque<>();
    private final ResponseFrames responses = new ResponseFrames();

    private final LongAdder forwarded = new LongAdder();
    private final LongAdder replayed = new LongAdder();
    private final LongAdder dropped = new LongAdder();
    private final LongAdder commands = new LongAdder();
    private final LongAdder acked = new LongAdder();
    private final LongAdder connects = new LongAdder();

    private volatile DeviceRef device;
    private volatile Jt808Version terminalVersion;
    private volatile Channel channel;
    private volatile State state = State.IDLE;
    private volatile boolean closed;
    private volatile boolean registeredThisConnection;
    private volatile String authCode;
    private volatile TerminalProfiles.Profile profile;
    private volatile Instant rejectedUntil;
    private volatile Instant connectedAt;
    private volatile Instant onlineSince;
    private volatile String lastError;
    private volatile Instant lastErrorAt;

    UpstreamLink(ForwardSpec.Target target, ForwardSpec.Context ctx, DeviceRef device, Jt808Version terminalVersion) {
        this.target = target;
        this.ctx = ctx;
        this.terminalId = device.terminalId();
        this.device = device;
        this.terminalVersion = terminalVersion == null ? Jt808Version.V2013 : terminalVersion;
        this.backoff = Backoff.exponential(ctx.props().getReconnectInitial(), ctx.props().getReconnectMax());
    }

    /** 终端号能不能放进 808 消息头（BCD，2019 版最多 20 位）。 */
    static boolean forwardable(String terminalId) {
        return terminalId != null && terminalId.matches("\\d{1,20}");
    }

    // ======================= 生命周期 =======================

    void start() {
        state = State.CONNECTING;
        // 鉴权码、注册信息要查库，不能在 IO 线程里做
        ctx.tasks().run("加载终端 " + terminalId + " 的上游鉴权码", () -> {
            authCode = ctx.store().authCode(target.id(), terminalId).orElse(null);
            profile = ctx.store().profile(terminalId).orElse(null);
            connect();
        });
    }

    void close(String reason) {
        if (closed) {
            return;
        }
        closed = true;
        state = State.CLOSED;
        Channel ch = channel;
        if (ch != null) {
            ch.close();
        }
        cacheLock.lock();
        try {
            dropped.add(cachedLocations.size());
            cachedLocations.clear();
        } finally {
            cacheLock.unlock();
        }
        log.debug("808 转发 {} → {} 链路关闭：{}", terminalId, target.name(), reason);
    }

    /** 档案变化（绑定车辆、改车牌）后更新，下次注册时用新的车牌。 */
    void updateDevice(DeviceRef device) {
        this.device = device;
    }

    private void connect() {
        if (closed) {
            return;
        }
        state = State.CONNECTING;
        connects.increment();
        // 先在虚拟线程里解析并检查地址，再连检查过的那个 IP：不在 IO 线程上做 DNS，也不给 DNS 重绑定留空子
        ctx.outbound().resolveAsync(target.host(), target.port()).whenComplete((address, e) -> {
            if (e != null) {
                error(Messages.get("forward.upstream.hostUnavailable", target.host(), OutboundGuard.describe(e)));
                scheduleReconnect();
            } else {
                connectTo(address);
            }
        });
    }

    private void connectTo(InetSocketAddress address) {
        if (closed) {
            return;
        }
        new Bootstrap().group(ctx.group()).channel(NioSocketChannel.class)
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, (int) ctx.props().getConnectTimeout().toMillis())
                .option(ChannelOption.TCP_NODELAY, true)
                .handler(new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel ch) {
                        int hb = target.heartbeatSeconds();
                        ch.pipeline().addLast(new IdleStateHandler(hb * 3 + 10, hb, 0, TimeUnit.SECONDS));
                        Jt808Codecs.addTo(ch.pipeline());
                        if (version() == Jt808Version.V2011) {
                            Jt808Codecs.setVersion(ch, Jt808Version.V2011);
                        }
                        ch.pipeline().addLast(new Handler());
                    }
                })
                .connect(address)
                .addListener((ChannelFuture f) -> {
                    if (!f.isSuccess()) {
                        error(Messages.get("forward.upstream.connectFailed", target.host(), String.valueOf(target.port()), f.cause().getMessage()));
                        scheduleReconnect();
                    }
                });
    }

    private void scheduleReconnect() {
        if (closed) {
            return;
        }
        state = State.BACKOFF;
        Instant now = ctx.clock().instant();
        Instant until = rejectedUntil;
        Duration delay = until != null && until.isAfter(now) ? Duration.between(now, until)
                : backoff.delay(reconnects.incrementAndGet());
        ctx.group().schedule(this::connect, delay.toMillis(), TimeUnit.MILLISECONDS);
    }

    // ======================= 上行 =======================

    /**
     * 终端的一帧（反转义后的 消息头+消息体+校验码）。在事件总线分区线程里调用。
     *
     * @param at 接入层收到这一帧的时间
     */
    void onTerminalFrame(byte[] raw, int msgId, Instant at) {
        if (closed) {
            return;
        }
        if (Jt808Frames.v2019(raw)) {
            terminalVersion = Jt808Version.V2019;
        }
        if (Jt808Frames.RESPONSES.contains(msgId)) {
            // 应答类只用来回复上游自己下发的指令，不原样转发（回的是本平台指令的流水号）
            responses.offer(msgId, raw, at);
            return;
        }
        if (SKIP.contains(msgId)) {
            return;
        }
        if (!Jt808Frames.valid(raw)) {
            dropped.increment();
            return;
        }
        Channel ch = channel;
        if (state != State.ONLINE || ch == null || !ch.isActive() || !ch.isWritable()) {
            // 上游没连上或写不动：位置先缓存，恢复后补传；其他消息时效性强，补了也没意义
            switch (msgId) {
                case MessageId.LOCATION -> cache(List.of(body(raw)));
                case MessageId.LOCATION_BATCH -> cache(batchItems(raw));
                default -> dropped.increment();
            }
            return;
        }
        write(ch, raw);
        forwarded.increment();
    }

    private void write(Channel ch, byte[] raw) {
        int sn = nextSerial();
        Jt808Version target = version();
        byte[] out = needsReheader(raw, target) ? Jt808Frames.reheader(raw, target, sn) : Jt808Frames.withSerial(raw, sn);
        ch.writeAndFlush(Unpooled.wrappedBuffer(out));
    }

    /** 消息头版本不同、或 2011/2013 之间格式不同的消息，要重写；其余只换流水号。 */
    private boolean needsReheader(byte[] raw, Jt808Version target) {
        Jt808Version frame = Jt808Frames.version(raw, terminalVersion);
        if (frame == target) {
            return false;
        }
        return !Jt808Frames.sameHeader(frame, target) || Jt808Frames.msgId(raw) == MessageId.DRIVER_INFO
                || Jt808Frames.msgId(raw) == MessageId.MULTIMEDIA_DATA;
    }

    private void cache(List<byte[]> bodies) {
        int limit = target.cacheLimit();
        cacheLock.lock();
        try {
            for (byte[] b : bodies) {
                if (limit == 0) {
                    dropped.increment();
                    continue;
                }
                if (cachedLocations.size() >= limit) {
                    // 满了丢最早的：越早的位置上游越不在乎
                    cachedLocations.pollFirst();
                    dropped.increment();
                }
                cachedLocations.addLast(b);
            }
        } finally {
            cacheLock.unlock();
        }
    }

    /** 上线后把缓存的位置补传：0x0704 盲区补报，一条不超过 1023 字节；2011 版没有 0x0704，逐条 0x0200。 */
    private void flushCache(Channel ch) {
        List<byte[]> items;
        cacheLock.lock();
        try {
            if (cachedLocations.isEmpty()) {
                return;
            }
            items = new ArrayList<>(cachedLocations);
            cachedLocations.clear();
        } finally {
            cacheLock.unlock();
        }
        Jt808Version v = version();
        if (v == Jt808Version.V2011) {
            for (byte[] b : items) {
                ch.write(new Jt808Message(header(MessageId.LOCATION), b));
            }
        } else {
            for (byte[] body : LocationBatches.blindArea(items)) {
                ch.write(new Jt808Message(header(MessageId.LOCATION_BATCH), body));
            }
        }
        ch.flush();
        replayed.add(items.size());
        log.info("808 转发 {} → {}：补传断线期间的位置 {} 个", terminalId, target.name(), items.size());
    }

    private static byte[] body(byte[] raw) {
        int offset = Jt808Frames.bodyOffset(raw);
        byte[] b = new byte[raw.length - 1 - offset];
        System.arraycopy(raw, offset, b, 0, b.length);
        return b;
    }

    private static List<byte[]> batchItems(byte[] raw) {
        try {
            return LocationBatches.items(body(raw));
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    // ======================= 注册鉴权 =======================

    private void register(Channel ch) {
        state = State.REGISTERING;
        registeredThisConnection = true;
        TerminalProfiles.Profile p = profile;
        DeviceRef d = device;
        var props = ctx.props();
        String plate = d.plateNo() != null ? d.plateNo() : p != null && p.plateNo() != null ? p.plateNo() : d.vin();
        Register r = new Register()
                .setProvince(p != null ? p.provinceId() : 0)
                .setCity(p != null ? p.cityId() : 0)
                .setMakerId(p != null && notBlank(p.makerId()) ? p.makerId() : props.getDefaultMakerId())
                .setModel(p != null && notBlank(p.model()) ? p.model() : props.getDefaultModel())
                .setTerminalId(p != null && notBlank(p.deviceNo()) ? p.deviceNo() : tail(terminalId, 7))
                .setPlateColor(d.plateColor() != null ? d.plateColor() : p != null ? p.plateColor() : 0)
                .setPlate(plate == null ? "" : plate);
        ch.writeAndFlush(new Jt808Message(header(MessageId.REGISTER), r));
    }

    private void authenticate(Channel ch) {
        state = State.AUTHENTICATING;
        Auth auth = version() == Jt808Version.V2019 ? new Auth(authCode, "", "") : new Auth(authCode);
        ch.writeAndFlush(new Jt808Message(header(MessageId.AUTH), auth));
    }

    private void onRegisterResponse(Channel ch, RegisterResponse r) {
        if (r.getResult() == RegisterResponse.SUCCESS && notBlank(r.getAuthCode())) {
            String code = r.getAuthCode();
            authCode = code;
            ctx.tasks().run("保存上游鉴权码", () -> ctx.store().saveAuthCode(target.id(), terminalId, code));
            authenticate(ch);
            return;
        }
        reject(ch, Messages.get("forward.upstream.registerRejected", registerResult(r.getResult())));
    }

    private void onGeneralResponse(Channel ch, GeneralResponse g) {
        if (g.getReplyMsgId() != MessageId.AUTH) {
            acked.increment();
            return;
        }
        if (g.isSuccess()) {
            online(ch);
            return;
        }
        // 鉴权码作废（上游重置了档案）：清掉，重新注册一次；这条连接上已经注册过还失败，说明上游不认这台车
        authCode = null;
        ctx.tasks().run("清除上游鉴权码", () -> ctx.store().clearAuthCode(target.id(), terminalId));
        if (!registeredThisConnection) {
            register(ch);
        } else {
            reject(ch, Messages.get("forward.upstream.authFailed", String.valueOf(g.getResult())));
        }
    }

    private void online(Channel ch) {
        state = State.ONLINE;
        onlineSince = ctx.clock().instant();
        reconnects.set(0);
        rejectedUntil = null;
        log.info("808 转发 {} → {} 已上线", terminalId, target.name());
        flushCache(ch);
    }

    private void reject(Channel ch, String reason) {
        error(reason);
        rejectedUntil = ctx.clock().instant().plus(ctx.props().getRegisterRejectDelay());
        ch.close();
    }

    // ======================= 上游下发的指令 =======================

    private void onCommand(Channel ch, Jt808Message msg) {
        Jt808Header h = msg.getHeader();
        int upSerial = h.getSerialNo();
        int msgId = h.getMsgId();
        if (msg.isFragment()) {
            // 分包没收齐：像终端一样每包先回通用应答，收齐后再整体下发
            sendGeneral(ch, upSerial, msgId, GeneralResponse.SUCCESS);
            return;
        }
        if (msg.isMalformed()) {
            sendGeneral(ch, upSerial, msgId, GeneralResponse.MESSAGE_ERROR);
            return;
        }
        CommandGateway gateway = ctx.gateway().get();
        if (gateway == null) {
            sendGeneral(ch, upSerial, msgId, GeneralResponse.UNSUPPORTED);
            return;
        }
        commands.increment();
        Instant sentAt = ctx.clock().instant();
        var command = new DeviceCommand.Raw(msgId, msg.getBody(), Messages.get("forward.upstream.cmdRemark").formatted(target.name(), msgId));
        try {
            gateway.send(terminalId, command, ctx.props().getCommandTimeout()).whenComplete((reply, err) -> {
                if (err != null) {
                    onCommandFailed(upSerial, msgId, err);
                } else {
                    replyUpstream(upSerial, msgId, reply, sentAt);
                }
            });
        } catch (RuntimeException e) {
            onCommandFailed(upSerial, msgId, e);
        }
    }

    private void replyUpstream(int upSerial, int msgId, CommandReply reply, Instant sentAt) {
        int replyId = reply.replyMessageId();
        if (replyId == MessageId.TERMINAL_GENERAL_RESPONSE || !Jt808Frames.RESPONSES.contains(replyId)) {
            withChannel(ch -> sendGeneral(ch, upSerial, msgId, resultCode(reply.status())));
            return;
        }
        // 专用应答：等那一帧原始报文，换上上游的流水号原样回；等不到退回通用应答
        responses.await(replyId, sentAt, ctx.props().getReplyFrameWait(), ctx.group().next())
                .thenAccept(frame -> withChannel(ch -> {
                    if (frame.isEmpty()) {
                        sendGeneral(ch, upSerial, msgId, resultCode(reply.status()));
                        return;
                    }
                    int sn = nextSerial();
                    byte[] raw = Jt808Frames.REPLY_WITH_SERIAL.contains(replyId)
                            ? Jt808Frames.withReplySerial(frame.get(), sn, upSerial) : Jt808Frames.withSerial(frame.get(), sn);
                    Jt808Version v = version();
                    ch.writeAndFlush(Unpooled.wrappedBuffer(needsReheader(raw, v) ? Jt808Frames.reheader(raw, v, sn) : raw));
                }));
    }

    private void onCommandFailed(int upSerial, int msgId, Throwable err) {
        Throwable cause = err instanceof CompletionException && err.getCause() != null ? err.getCause() : err;
        if (cause instanceof BizException b && b.getError() == CommonError.COMMAND_TIMEOUT) {
            // 终端没应答：上游那边同样会超时，不替终端编一个结果
            log.debug("808 转发 {} 上游指令 0x{} 终端应答超时", terminalId, Integer.toHexString(msgId));
            return;
        }
        int result = cause instanceof BizException b && b.getError() == CommonError.COMMAND_UNSUPPORTED
                ? GeneralResponse.UNSUPPORTED : GeneralResponse.FAILURE;
        withChannel(ch -> sendGeneral(ch, upSerial, msgId, result));
    }

    private void sendGeneral(Channel ch, int upSerial, int msgId, int result) {
        ch.writeAndFlush(new Jt808Message(header(MessageId.TERMINAL_GENERAL_RESPONSE),
                new GeneralResponse(upSerial, msgId, result)));
    }

    private void withChannel(java.util.function.Consumer<Channel> action) {
        Channel ch = channel;
        if (ch != null && ch.isActive()) {
            action.accept(ch);
        }
    }

    static int resultCode(CommandReply.Status status) {
        return switch (status) {
            case SUCCESS -> GeneralResponse.SUCCESS;
            case FAILURE -> GeneralResponse.FAILURE;
            case BAD_MESSAGE -> GeneralResponse.MESSAGE_ERROR;
            case UNSUPPORTED -> GeneralResponse.UNSUPPORTED;
            case ALARM_CONFIRMED -> GeneralResponse.ALARM_CONFIRMED;
        };
    }

    // ======================= Netty =======================

    private final class Handler extends SimpleChannelInboundHandler<Jt808Message> {

        @Override
        public void channelActive(ChannelHandlerContext c) {
            Channel ch = c.channel();
            if (closed) {
                ch.close();
                return;
            }
            channel = ch;
            if (closed) {
                // 和 close() 赛跑：它可能在上面的判断之后、赋值之前读过 channel，这里补关，免得留下一条没人管的连接
                ch.close();
                return;
            }
            connectedAt = ctx.clock().instant();
            registeredThisConnection = false;
            if (authCode != null) {
                authenticate(ch);
            } else {
                register(ch);
            }
            ch.eventLoop().schedule(() -> {
                if (state != State.ONLINE && ch.isActive()) {
                    error(Messages.get("forward.upstream.loginTimeout", String.valueOf(LOGIN_TIMEOUT.toSeconds())));
                    ch.close();
                }
            }, LOGIN_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        }

        @Override
        public void channelInactive(ChannelHandlerContext c) {
            if (channel == c.channel()) {
                channel = null;
            }
            onlineSince = null;
            if (!closed) {
                log.debug("808 转发 {} → {} 断开，稍后重连", terminalId, target.name());
                scheduleReconnect();
            }
        }

        @Override
        protected void channelRead0(ChannelHandlerContext c, Jt808Message msg) {
            Channel ch = c.channel();
            switch (msg.getMsgId()) {
                case MessageId.REGISTER_RESPONSE -> onRegisterResponse(ch, msg.getBody());
                case MessageId.PLATFORM_GENERAL_RESPONSE -> {
                    if (msg.getBody() instanceof GeneralResponse g) {
                        onGeneralResponse(ch, g);
                    }
                }
                default -> {
                    if (SWALLOW.contains(msg.getMsgId())) {
                        log.debug("808 转发 {} 上游消息 {} 已消化", terminalId, msg);
                    } else if (state == State.ONLINE) {
                        onCommand(ch, msg);
                    }
                }
            }
        }

        @Override
        public void userEventTriggered(ChannelHandlerContext c, Object evt) {
            if (evt instanceof IdleStateEvent e) {
                if (e.state() == IdleState.WRITER_IDLE && state == State.ONLINE) {
                    c.writeAndFlush(new Jt808Message(header(MessageId.HEARTBEAT), null));
                } else if (e.state() == IdleState.READER_IDLE) {
                    error(Messages.get("forward.upstream.idle"));
                    c.close();
                }
                return;
            }
            c.fireUserEventTriggered(evt);
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext c, Throwable cause) {
            error(Messages.get("forward.upstream.linkError", cause.getMessage()));
            c.close();
        }
    }

    // ======================= 工具 =======================

    private Jt808Version version() {
        return target.version().resolve(terminalVersion);
    }

    private Jt808Header header(int msgId) {
        return Jt808Header.of(version(), terminalId, msgId, nextSerial());
    }

    private int nextSerial() {
        return serial.getAndIncrement() & 0xFFFF;
    }

    private void error(String message) {
        lastError = message;
        lastErrorAt = ctx.clock().instant();
        log.debug("808 转发 {} → {}：{}", terminalId, target.name(), message);
    }

    private static String registerResult(int result) {
        return switch (result) {
            case RegisterResponse.VEHICLE_REGISTERED -> Messages.get("forward.register.VEHICLE_REGISTERED");
            case RegisterResponse.VEHICLE_NOT_FOUND -> Messages.get("forward.register.VEHICLE_NOT_FOUND");
            case RegisterResponse.TERMINAL_REGISTERED -> Messages.get("forward.register.TERMINAL_REGISTERED");
            case RegisterResponse.TERMINAL_NOT_FOUND -> Messages.get("forward.register.TERMINAL_NOT_FOUND");
            default -> Messages.get("forward.register.other", String.valueOf(result));
        };
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static String tail(String s, int n) {
        return s.length() <= n ? s : s.substring(s.length() - n);
    }

    // ======================= 状态 =======================

    ForwardLinkStatus status() {
        int cached;
        cacheLock.lock();
        try {
            cached = cachedLocations.size();
        } finally {
            cacheLock.unlock();
        }
        DeviceRef d = device;
        return new ForwardLinkStatus(target.id(), terminalId, d.plateNo(), state, state == State.ONLINE, connectedAt, onlineSince,
                forwarded.sum(), replayed.sum(), dropped.sum(), commands.sum(), acked.sum(), cached, connects.sum(),
                lastError, lastErrorAt);
    }

    DeviceRef device() {
        return device;
    }

    ForwardLinkStatus.State state() {
        return state;
    }
}

package io.github.xiaowuiot.vehicle.media.stream;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;

import io.github.xiaowuiot.protocol.jt1078.media.MediaStream;
import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.media.MediaError;
import lombok.extern.slf4j.Slf4j;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 所有流的调度中心：按需拉流、引用计数、宽限期关流、等推流超时、推流鉴权。
 * <pre>
 * 打开 ─▶ 这路流已经在？──是──▶ 共用（终端只推一份）
 *                    └─否──▶ 登记，下发 0x9101 / 0x9201（回放会替换同通道正在放的那段）
 * 终端推流 ─▶ claim：只认登记过的 终端号+通道，其余连接断开
 * 最后一个观看者离开 ─▶ 记下空闲起点 ─▶ 宽限期内没人再来 ─▶ 关流并下发 0x9102 / 0x9202
 * 等推流超过 publishTimeout ─▶ 关流（观看者断开，页面提示失败）
 * </pre>
 * 状态变化都在一把 {@link ReentrantLock} 里做（频率很低，且锁里不做 IO）；关流的善后（断开观看者、踢推流连接、
 * 下发指令、通知监听器）放在锁外。收帧不经过这里，直接进 {@link MediaStream}，不受这把锁影响。
 * <p>
 * 时间全部来自注入的 {@link Clock}，超时由外部定时调用 {@link #sweep()} 判断——测试里拨动时钟、手动 sweep 即可。
 */
@Slf4j
public class StreamManager {

    /**
     * @param idleTimeout         没人看多久关流
     * @param publishTimeout      等推流 / 等重连多久算失败
     * @param maxStreams          同时存在的流上限
     * @param maxViewersPerStream 单路观看上限（含对讲）
     */
    public record Limits(Duration idleTimeout, Duration publishTimeout, int maxStreams, int maxViewersPerStream) {
    }

    /**
     * @param created true 表示这次请求新建了流（下发了开流指令），false 表示共用已有的流
     */
    public record Opened(StreamSession session, boolean created) {
    }

    private final StreamSignaling signaling;
    private final Clock clock;
    private final Limits limits;
    private final List<StreamListener> listeners;
    private final ReentrantLock lock = new ReentrantLock();
    private final Map<StreamId, StreamSession> sessions = new ConcurrentHashMap<>();
    private volatile boolean shuttingDown;

    public StreamManager(StreamSignaling signaling, Clock clock, Limits limits, List<StreamListener> listeners) {
        this.signaling = signaling;
        this.clock = clock;
        this.limits = limits;
        this.listeners = List.copyOf(listeners);
    }

    // ======================= 打开 / 关闭 =======================

    /**
     * 打开一路流：已经存在就共用，否则登记并下发开流指令（异步，结果见 {@link StreamSession#started()}）。
     */
    public Opened open(StreamSpec spec) {
        StreamId id = spec.streamId();
        StreamSession created;
        Closing replaced = null;
        lock.lock();
        try {
            if (shuttingDown) {
                throw BizException.i18n(CommonError.UNAVAILABLE, "media.stream.stopping");
            }
            StreamSession existing = sessions.get(id);
            if (existing != null) {
                if (!(spec instanceof StreamSpec.Playback)) {
                    // 实时视频和对讲共用「终端号-通道-live」这个标识，但下发的数据类型不同（0 音视频 / 2 对讲）：
                    // 不能让对讲搭上一路视频流（终端没开对讲，声音发过去不会播），也不能让视频搭上对讲流（没有画面）
                    if (existing.spec().getClass() != spec.getClass()) {
                        throw BizException.i18n(CommonError.CONFLICT, "media.stream.purposeConflict", id,
                                existing.spec().purpose(), spec.purpose());
                    }
                    return new Opened(existing, false);
                }
                // 回放每次都是新的时间段：替换旧的那段，不给终端发停止（马上要发新的 0x9201）
                replaced = detach(existing, CloseReason.REPLACED);
            }
            if (sessions.size() >= limits.maxStreams()) {
                throw BizException.i18n(MediaError.TOO_MANY_STREAMS, "media.stream.limitReached", String.valueOf(sessions.size()));
            }
            created = new StreamSession(spec, clock.instant());
            sessions.put(id, created);
        } finally {
            lock.unlock();
        }
        if (replaced != null) {
            finish(replaced);
        }
        log.info("打开 {}（{}），下发开流指令", id, spec.purpose());
        startSignal(created);
        return new Opened(created, true);
    }

    private void startSignal(StreamSession session) {
        CompletableFuture<CommandReply> reply;
        try {
            reply = signaling.start(session.spec());
        } catch (RuntimeException e) {
            reply = CompletableFuture.failedFuture(e);
        }
        reply.whenComplete((r, error) -> {
            if (error != null || !r.success()) {
                log.info("{} 开流失败：{}", session.id(), error != null ? rootMessage(error)
                        : "终端应答 " + r.status() + "（下发的推流地址 " + signaling.target(session.spec()) + "）");
                close(session, CloseReason.START_FAILED);
            } else {
                lock.lock();
                try {
                    if (session.phase() instanceof StreamPhase.Requesting) {
                        session.phase(new StreamPhase.Awaiting(clock.instant(), false));
                    }
                } finally {
                    lock.unlock();
                }
            }
            // 先改阶段再通知等待的调用方：调用方拿到失败时，这路流已经关掉了
            if (error != null) {
                session.started().completeExceptionally(error);
            } else {
                session.started().complete(r);
            }
        });
    }

    /** 关闭一路流；不存在返回 false。 */
    public boolean close(StreamId id, CloseReason reason) {
        StreamSession s = sessions.get(id);
        return s != null && close(s, reason);
    }

    private boolean close(StreamSession session, CloseReason reason) {
        Closing closing;
        lock.lock();
        try {
            if (sessions.get(session.id()) != session) {
                return false;
            }
            closing = detach(session, reason);
        } finally {
            lock.unlock();
        }
        finish(closing);
        return true;
    }

    /**
     * 「我不看了」：没有人在看（播放器已断开）就立刻关流，不等宽限期；还有人在看则什么都不做。
     *
     * @return 还在看的人数
     */
    public int release(StreamId id) {
        Closing closing;
        lock.lock();
        try {
            StreamSession s = sessions.get(id);
            if (s == null) {
                return 0;
            }
            if (s.viewers() > 0) {
                return s.viewers();
            }
            closing = detach(s, CloseReason.STOPPED);
        } finally {
            lock.unlock();
        }
        finish(closing);
        return 0;
    }

    // ======================= 观看 =======================

    /**
     * 加一个观看者（HTTP-FLV）。名额在锁里占好再把观看者交给 {@link MediaStream}，后者会马上补发序列头和整组画面。
     */
    public ViewerLease attachViewer(StreamId id, MediaStream.Subscriber subscriber) {
        StreamSession s = reserveViewer(id);
        s.media().addSubscriber(subscriber);
        return new ViewerLease(s, () -> {
            s.media().removeSubscriber(subscriber);
            leave(s);
        });
    }

    /** 对讲：算一个观看者（对讲没结束不会因为没人看被关），只收这路流的声音。 */
    public ViewerLease attachTalker(StreamId id, MediaStream.Subscriber audio) {
        StreamSession s = reserveViewer(id);
        s.media().addAudioSubscriber(audio);
        return new ViewerLease(s, () -> {
            s.media().removeAudioSubscriber(audio);
            leave(s);
        });
    }

    /**
     * 外部持有：不收帧，只占一个观看名额让流保持打开。视频转发用它代表「流媒体服务器那边还有人在看」，
     * 归还后和普通观看者离开一样处理。
     */
    public ViewerLease hold(StreamId id) {
        StreamSession s = reserveViewer(id);
        return new ViewerLease(s, () -> leave(s));
    }

    /** 只听声音：不算观看人数，画面没人看了声音跟着断。 */
    public ViewerLease attachListener(StreamId id, MediaStream.Subscriber audio) {
        StreamSession s = find(id).orElseThrow(() -> new BizException(MediaError.STREAM_NOT_FOUND));
        s.listenerCount().incrementAndGet();
        s.media().addAudioSubscriber(audio);
        return new ViewerLease(s, () -> {
            s.media().removeAudioSubscriber(audio);
            s.listenerCount().decrementAndGet();
        });
    }

    private StreamSession reserveViewer(StreamId id) {
        lock.lock();
        try {
            StreamSession s = sessions.get(id);
            if (s == null) {
                throw new BizException(MediaError.STREAM_NOT_FOUND);
            }
            if (s.viewers() >= limits.maxViewersPerStream()) {
                throw BizException.i18n(MediaError.TOO_MANY_VIEWERS, "media.stream.viewerLimitReached", id, String.valueOf(s.viewers()));
            }
            s.viewerJoined();
            return s;
        } finally {
            lock.unlock();
        }
    }

    private void leave(StreamSession s) {
        lock.lock();
        try {
            s.viewerLeft(clock.instant());
        } finally {
            lock.unlock();
        }
    }

    // ======================= 推流 =======================

    /**
     * 终端推流连接上某个通道的第一个包到了：认领一路登记过的流。没有登记过返回空，调用方应断开或丢弃。
     * <p>
     * 同一终端同一通道可能同时有实时和回放：优先给「正在等推流」的那路，都在等时给最近请求的；
     * 都在推（终端换了一条连接重推）则认为是替换，新连接顶掉旧连接。
     *
     * @param sim 推流包里的 SIM 卡号（BCD 原样，带前导 0）
     */
    public Optional<StreamSession> claim(String sim, int channel, IngestRoute route, Publisher publisher) {
        String key = StreamId.normalize(sim);
        StreamSession chosen = null;
        Publisher previous = null;
        lock.lock();
        try {
            if (shuttingDown) {
                return Optional.empty();
            }
            for (StreamSession s : sessions.values()) {
                StreamId id = s.id();
                if (id.channel() != channel || !route.accepts(id.kind()) || !id.terminalKey().equals(key)) {
                    continue;
                }
                if (chosen == null || better(s, chosen)) {
                    chosen = s;
                }
            }
            if (chosen == null) {
                return Optional.empty();
            }
            previous = chosen.publisher().filter(p -> p != publisher).orElse(null);
            chosen.phase(new StreamPhase.Publishing(clock.instant(), publisher));
        } finally {
            lock.unlock();
        }
        if (previous != null) {
            previous.kick(Messages.get("media.close.publisherReplaced"));
        }
        log.info("{} 开始推流 {}（{}）", publisher.remoteAddress(), chosen.id(), chosen.spec().purpose());
        StreamSession s = chosen;
        listeners.forEach(l -> safely(() -> l.onPublish(s), s));
        return Optional.of(chosen);
    }

    private static boolean better(StreamSession candidate, StreamSession current) {
        boolean cw = candidate.phase().waitingForPublisher();
        boolean pw = current.phase().waitingForPublisher();
        return cw != pw ? cw : candidate.createdAt().isAfter(current.createdAt());
    }

    /**
     * 推流连接断开。不是当前推流者（已被顶替）时忽略。回放断开说明放完了，直接结束；
     * 实时流还有人看就等终端重连，没人看就关掉。
     */
    public void publisherGone(StreamSession session, Publisher publisher) {
        Closing closing;
        lock.lock();
        try {
            if (!(session.phase() instanceof StreamPhase.Publishing p) || p.publisher() != publisher
                    || sessions.get(session.id()) != session) {
                return;
            }
            if (session.id().kind() == StreamId.Kind.PLAYBACK) {
                closing = detach(session, CloseReason.PLAYBACK_FINISHED);
            } else if (session.viewers() > 0) {
                session.phase(new StreamPhase.Awaiting(clock.instant(), true));
                log.info("{} 推流断开，等终端重连（{} 人在看）", session.id(), session.viewers());
                return;
            } else {
                closing = detach(session, CloseReason.PUBLISHER_GONE);
            }
        } finally {
            lock.unlock();
        }
        finish(closing);
    }

    // ======================= 巡检 =======================

    /** 定时调用（每秒一次）：采样码率，关掉没人看的、等推流超时的流。 */
    public void sweep() {
        Instant now = clock.instant();
        List<Closing> closings = new ArrayList<>();
        lock.lock();
        try {
            for (StreamSession s : sessions.values()) {
                s.sample(now);
                CloseReason reason = expired(s, now);
                if (reason != null) {
                    closings.add(detach(s, reason));
                }
            }
        } finally {
            lock.unlock();
        }
        closings.forEach(this::finish);
    }

    private CloseReason expired(StreamSession s, Instant now) {
        StreamPhase phase = s.phase();
        if (phase.waitingForPublisher() && !now.isBefore(phase.since().plus(limits.publishTimeout()))) {
            return CloseReason.PUBLISH_TIMEOUT;
        }
        Instant idle = s.idleSince();
        if (s.viewers() == 0 && idle != null && !now.isBefore(idle.plus(limits.idleTimeout()))) {
            return CloseReason.IDLE;
        }
        return null;
    }

    /** 优雅停机：关掉所有流并通知终端停推，之后不再接受新流。 */
    public void shutdown() {
        List<Closing> closings = new ArrayList<>();
        lock.lock();
        try {
            shuttingDown = true;
            for (StreamSession s : List.copyOf(sessions.values())) {
                closings.add(detach(s, CloseReason.SHUTDOWN));
            }
        } finally {
            lock.unlock();
        }
        closings.forEach(this::finish);
        if (!closings.isEmpty()) {
            log.info("媒体服务停止，关闭 {} 路流", closings.size());
        }
    }

    // ======================= 查询 =======================

    public Optional<StreamSession> find(StreamId id) {
        return Optional.ofNullable(sessions.get(id));
    }

    public Collection<StreamSession> sessions() {
        return List.copyOf(sessions.values());
    }

    public int streamCount() {
        return sessions.size();
    }

    public int viewerCount() {
        int n = 0;
        for (StreamSession s : sessions.values()) {
            n += s.viewers();
        }
        return n;
    }

    public Limits limits() {
        return limits;
    }

    // ======================= 内部 =======================

    /** 一路要关的流：锁里摘下来，锁外善后。 */
    private record Closing(StreamSession session, StreamPhase previous, CloseReason reason) {
    }

    /** 在锁里调用：从登记处摘掉、标记关闭。之后终端再推上来会被拒绝，有人点播放会重新开流。 */
    private Closing detach(StreamSession s, CloseReason reason) {
        sessions.remove(s.id(), s);
        StreamPhase previous = s.phase();
        s.phase(new StreamPhase.Closed(clock.instant(), reason));
        return new Closing(s, previous, reason);
    }

    /** 锁外善后：断开观看者和推流者，需要时让终端停推，通知监听器。都不阻塞。 */
    private void finish(Closing c) {
        StreamSession s = c.session();
        log.info("关闭 {}（{}），原因：{}，共收 {} 帧", s.id(), s.spec().purpose(), c.reason().label(), s.media().frames());
        safely(s.media()::close, s);
        if (c.previous() instanceof StreamPhase.Publishing p) {
            safely(() -> p.publisher().kick(c.reason().label()), s);
        }
        if (c.reason().notifyTerminal()) {
            safely(() -> signaling.stop(s.spec()), s);
        }
        listeners.forEach(l -> safely(() -> l.onClosed(s, c.reason()), s));
    }

    private static void safely(Runnable r, StreamSession s) {
        try {
            r.run();
        } catch (RuntimeException e) {
            log.warn("{} 回调处理失败", s.id(), e);
        }
    }

    private static String rootMessage(Throwable e) {
        Throwable t = e;
        while ((t instanceof CompletionException
                || t instanceof ExecutionException) && t.getCause() != null) {
            t = t.getCause();
        }
        return t.getMessage() != null ? t.getMessage() : t.toString();
    }
}

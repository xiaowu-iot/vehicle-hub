package io.github.xiaowuiot.vehicle.media.forward;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.media.stream.StreamId;
import io.github.xiaowuiot.vehicle.media.stream.StreamManager;
import io.github.xiaowuiot.vehicle.media.stream.StreamSession;
import io.github.xiaowuiot.vehicle.media.stream.StreamSpec;
import io.github.xiaowuiot.vehicle.media.stream.ViewerLease;
import lombok.extern.slf4j.Slf4j;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * 视频转发的流生命周期：第三方在 ZLMediaKit 上看一路流期间，平台替他们「持有」这路流。
 * <pre>
 * on_stream_not_found ─▶ acquire：打开实时流（第一个请求才下发 0x9101，平台里已有人看就共用），
 *                         占一个观看名额（{@link StreamManager#hold}），终端推上来后 RTMP 推给 ZLMediaKit
 * on_play             ─▶ 有人在看，持有期顺延
 * on_stream_none_reader ▶ 持有到期时间改成「现在 + 宽限期」，宽限期内有人再来直接出画面
 * 巡检（每 2 秒）     ─▶ 到期的持有先问 ZLMediaKit（getMediaList）：还有人看就顺延，没人看就释放
 * 释放               ─▶ 停推 RTMP、归还名额；平台里也没人在看就立刻关流并下发 0x9102
 * </pre>
 * 巡检兜底了回调丢失（ZLMediaKit 重启、没配 on_stream_none_reader）：持有不会永远占着终端流量。
 * 问不通 ZLMediaKit 时按没人看处理（宁可断第三方，不让终端一直推）。流被别的原因关掉（终端断开、等推流超时）时
 * 持有随之作废，第三方重新打开地址会触发新的 on_stream_not_found。
 */
@Slf4j
public class ForwardManager implements AutoCloseable {

    /**
     * 一路被持有的流。
     *
     * @param until 持有到期时间，到期后巡检确认没人看才释放
     */
    public record HoldView(StreamId streamId, String stream, Instant since, Instant until, boolean publishing,
                           int viewers) {
    }

    private static final class Hold {
        final StreamSession session;
        final ViewerLease lease;
        final Instant since;
        volatile Instant until;

        Hold(StreamSession session, ViewerLease lease, Instant since, Instant until) {
            this.session = session;
            this.lease = lease;
            this.since = since;
            this.until = until;
        }
    }

    private final StreamManager streams;
    private final ForwardRelay relay;
    private final ZlmClient zlm;
    private final Supplier<ForwardSettings> settings;
    private final Clock clock;
    /** 从下发开流到 ZLMediaKit 上有画面最多要多久：持有起初的到期时间是它加宽限期。 */
    private final Duration startup;
    private final Map<StreamId, Hold> holds = new ConcurrentHashMap<>();
    private final ReentrantLock lock = new ReentrantLock();
    private ScheduledExecutorService sweeper;

    public ForwardManager(StreamManager streams, ForwardRelay relay, ZlmClient zlm, Supplier<ForwardSettings> settings,
                          Clock clock, Duration startup) {
        this.streams = streams;
        this.relay = relay;
        this.zlm = zlm;
        this.settings = settings;
        this.clock = clock;
        this.startup = startup;
    }

    public void start() {
        sweeper = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("vh-forward-sweeper").factory());
        sweeper.scheduleWithFixedDelay(this::safeSweep, 2, 2, TimeUnit.SECONDS);
    }

    @Override
    public void close() {
        if (sweeper != null) {
            sweeper.shutdownNow();
        }
    }

    /**
     * 第三方要看这路流（on_stream_not_found）。已经持有则顺延；否则开流并持有。开流指令异步下发，
     * 失败（终端不在线、拒绝）时持有自动释放。调用方在虚拟线程里调用。
     */
    public void acquire(StreamId id) {
        ForwardSettings s = settings.get();
        Instant now = clock.instant();
        Hold hold;
        lock.lock();
        try {
            Hold existing = holds.get(id);
            if (existing != null && !existing.session.closed()) {
                existing.until = later(existing.until, now.plus(s.grace()));
                return;
            }
            if (existing != null) {
                drop(existing);
            }
            StreamSession session;
            ViewerLease lease;
            try {
                session = streams.open(new StreamSpec.Live(id.terminalId(), id.channel(), s.streamType(), s.audio()))
                        .session();
                lease = streams.hold(id);
            } catch (BizException e) {
                log.info("视频转发 {} 开流失败：{}", id, e.getMessage());
                return;
            }
            hold = new Hold(session, lease, now, now.plus(startup).plus(s.grace()));
            holds.put(id, hold);
            relay.start(session);
        } finally {
            lock.unlock();
        }
        log.info("视频转发：开始转发 {}", id);
        hold.session.started().whenComplete((reply, error) -> {
            if (error != null || !reply.success()) {
                release(hold, "终端没有开流");
            }
        });
    }

    /** 有人在看（on_play 放行）：持有期至少再延一个宽限期。 */
    public void readerSeen(StreamId id) {
        Hold hold = holds.get(id);
        if (hold != null) {
            hold.until = later(hold.until, clock.instant().plus(settings.get().grace()));
        }
    }

    /**
     * ZLMediaKit 报告没人看了（on_stream_none_reader）：宽限期后由巡检确认、释放。
     *
     * @return 是否是平台持有的流
     */
    public boolean noReader(StreamId id) {
        Hold hold = holds.get(id);
        if (hold == null) {
            return false;
        }
        hold.until = clock.instant().plus(settings.get().grace());
        return true;
    }

    public boolean holding(StreamId id) {
        return holds.containsKey(id);
    }

    public List<HoldView> holds() {
        return holds.entrySet().stream()
                .map(e -> new HoldView(e.getKey(), ForwardUrls.streamName(e.getKey()), e.getValue().since,
                        e.getValue().until, e.getValue().session.publishing(), e.getValue().session.viewers()))
                .sorted(Comparator.comparing(HoldView::since))
                .toList();
    }

    /** 巡检：作废已关闭的流，到期的持有问过 ZLMediaKit 后顺延或释放；转发关掉时全部释放。 */
    void sweep() {
        ForwardSettings s = settings.get();
        if (!s.enabled()) {
            List.copyOf(holds.values()).forEach(h -> release(h, "视频转发已关闭"));
            return;
        }
        Instant now = clock.instant();
        List<Hold> expired = new ArrayList<>();
        for (Hold h : List.copyOf(holds.values())) {
            if (h.session.closed()) {
                drop(h);
            } else if (!now.isBefore(h.until)) {
                expired.add(h);
            }
        }
        if (expired.isEmpty()) {
            return;
        }
        Map<String, Integer> readers;
        try {
            readers = zlm.readers(s.apiUrl(), s.apiSecret(), s.app());
        } catch (BizException e) {
            log.warn("视频转发：查询 ZLMediaKit 观看人数失败，按没人看处理：{}", e.getMessage());
            readers = Map.of();
        }
        for (Hold h : expired) {
            if (readers.getOrDefault(ForwardUrls.streamName(h.session.id()), 0) > 0) {
                h.until = now.plus(s.grace());
            } else {
                release(h, "没人观看");
            }
        }
    }

    private void safeSweep() {
        try {
            sweep();
        } catch (RuntimeException e) {
            log.error("视频转发巡检失败", e);
        }
    }

    /** 释放持有：停推、归还名额，平台里也没人看就立刻关流（不再等宽限期，宽限期已经在这边等过了）。 */
    private void release(Hold hold, String why) {
        StreamId id = hold.session.id();
        // 摘除持有和停推在同一把锁里，不会误停紧接着重新持有的那一次转推
        lock.lock();
        try {
            if (!holds.remove(id, hold)) {
                return;
            }
            relay.stop(id);
        } finally {
            lock.unlock();
        }
        hold.lease.close();
        // 同一路流可能已经关掉又被别人重新打开：只动自己持有的那一个
        if (streams.find(id).filter(s -> s == hold.session).isPresent()) {
            int viewers = streams.release(id);
            log.info("视频转发：停止转发 {}（{}），平台里还有 {} 人在看", id, why, viewers);
        }
    }

    /** 流已经被别的原因关掉：只清理持有，不再动流。 */
    private void drop(Hold hold) {
        lock.lock();
        try {
            if (!holds.remove(hold.session.id(), hold)) {
                return;
            }
            relay.stop(hold.session.id());
        } finally {
            lock.unlock();
        }
        hold.lease.close();
    }

    private static Instant later(Instant a, Instant b) {
        return a.isAfter(b) ? a : b;
    }
}

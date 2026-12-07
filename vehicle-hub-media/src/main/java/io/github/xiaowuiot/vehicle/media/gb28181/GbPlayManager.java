package io.github.xiaowuiot.vehicle.media.gb28181;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.gb28181.GbInvite;
import io.github.xiaowuiot.vehicle.core.gb28181.GbMediaTarget;
import io.github.xiaowuiot.vehicle.core.gb28181.GbSignaling;
import io.github.xiaowuiot.vehicle.media.forward.ForwardSettings;
import io.github.xiaowuiot.vehicle.media.forward.ZlmClient;
import lombok.extern.slf4j.Slf4j;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * 国标点播的生命周期，和视频转发同一套思路：拿地址不点播，真正有人播放时才 INVITE，没人看了 BYE。
 * <pre>
 * on_stream_not_found ─▶ acquire：openRtpServer 开收流端口 → INVITE（SDP 里是 ZLMediaKit 的地址、端口、SSRC）
 *                         → 设备 200 OK 后平台回 ACK，设备往 ZLMediaKit 推 PS 流；多人看同一路直接共用
 * on_play             ─▶ 有人在看，持有期顺延
 * on_stream_none_reader ▶ 持有到期时间改成「现在 + 宽限期」，宽限期内有人再来直接出画面
 * 巡检（每 2 秒）     ─▶ 到期的先问 ZLMediaKit 还有没有人看：有就顺延，没有就释放
 * on_rtp_server_timeout ▶ 设备 INVITE 后不推流、推一半断了：释放
 * 设备挂断 / 下线     ─▶ 释放（不再发 BYE）
 * 释放               ─▶ BYE、closeRtpServer、归还 SSRC
 * </pre>
 * 每路流一个收流端口（{@code openRtpServer port=0}，从 ZLMediaKit 的 rtp_proxy.port_range 里分配）：
 * 只有这样流名才能是 {@code 设备_通道}、才有 on_rtp_server_timeout；ZLMediaKit 的共享收流端口按 SSRC 给流命名，
 * 做不到「先发地址后点播」。巡检兜底回调丢失：问不通 ZLMediaKit 时按没人看处理，不让设备一直推。
 */
@Slf4j
public class GbPlayManager implements AutoCloseable {

    /**
     * 一路正在点播的国标流。
     *
     * @param port  ZLMediaKit 分配的收流端口，还没开好为 0
     * @param state STARTING 正在开 / PLAYING 设备已应答
     */
    public record PlayView(String stream, String deviceId, String channelId, String ssrc, int port, String state,
                           Instant since, Instant until) {
    }

    private static final class Play {
        final String deviceId;
        final String channelId;
        final String stream;
        final String ssrc;
        final Instant since;
        volatile int port;
        volatile String callId;
        volatile Instant until;

        Play(String deviceId, String channelId, String stream, String ssrc, Instant since, Instant until) {
            this.deviceId = deviceId;
            this.channelId = channelId;
            this.stream = stream;
            this.ssrc = ssrc;
            this.since = since;
            this.until = until;
        }
    }

    private final GbSignaling signaling;
    private final ZlmClient zlm;
    private final Supplier<ForwardSettings> forward;
    private final Supplier<GbMediaSettings> settings;
    private final Clock clock;
    private final Duration startup;
    private final Map<String, Play> plays = new ConcurrentHashMap<>();
    private final GbSsrcPool ssrcs = new GbSsrcPool();
    private final ReentrantLock lock = new ReentrantLock();
    private ScheduledExecutorService sweeper;

    public GbPlayManager(GbSignaling signaling, ZlmClient zlm, Supplier<ForwardSettings> forward,
                         Supplier<GbMediaSettings> settings, Clock clock, Duration startup) {
        this.signaling = signaling;
        this.zlm = zlm;
        this.forward = forward;
        this.settings = settings;
        this.clock = clock;
        this.startup = startup;
    }

    public void start() {
        sweeper = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("vh-gb28181-sweeper").factory());
        sweeper.scheduleWithFixedDelay(this::safeSweep, 2, 2, TimeUnit.SECONDS);
    }

    @Override
    public void close() {
        if (sweeper != null) {
            sweeper.shutdownNow();
        }
        // 停机时挂断所有点播，不让设备对着关掉的端口一直推
        List.copyOf(plays.values()).forEach(p -> release(p, "平台停止", true));
    }

    /**
     * 有人要看这一路（on_stream_not_found）。已经在点播就顺延；否则开收流端口、发 INVITE。阻塞到设备应答，
     * 调用方在虚拟线程里调用。
     */
    public void acquire(String deviceId, String channelId) {
        String stream = GbStreams.name(deviceId, channelId);
        ForwardSettings f = forward.get();
        GbMediaSettings g = settings.get();
        Instant now = clock.instant();
        Play play;
        lock.lock();
        try {
            Play existing = plays.get(stream);
            if (existing != null) {
                existing.until = later(existing.until, now.plus(f.grace()));
                return;
            }
            if (!signaling.online(deviceId)) {
                log.info("国标点播 {}：设备不在线", stream);
                return;
            }
            play = new Play(deviceId, channelId, stream, ssrcs.allocate(g.domain()), now,
                    now.plus(startup).plus(f.grace()));
            plays.put(stream, play);
        } finally {
            lock.unlock();
        }
        try {
            play.port = openRtpServer(f, g, stream);
            if (plays.get(stream) != play) {
                closeRtpServer(f, g.app(), stream);
                return;
            }
            GbInvite invite = signaling.invite(deviceId, channelId,
                    new GbMediaTarget(g.mediaIp(), play.port, play.ssrc, g.transport()))
                    .get(startup.toMillis(), TimeUnit.MILLISECONDS);
            play.callId = invite.callId();
            if (plays.get(stream) != play) {
                // 等设备应答期间已经被释放（没人看了、端口超时）：补一个 BYE
                signaling.bye(invite.callId());
                return;
            }
            log.info("国标点播：开始 {}（{}:{}，SSRC {}，{}）", stream, g.mediaIp(), play.port, invite.ssrc(), g.transport());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            release(play, "被中断", true);
        } catch (ExecutionException | CompletionException | TimeoutException | BizException e) {
            Throwable cause = e.getCause() != null && !(e instanceof BizException) ? e.getCause() : e;
            log.info("国标点播 {} 失败：{}", stream, cause.getMessage());
            release(play, "点播失败", true);
        } catch (RuntimeException e) {
            log.warn("国标点播 {} 出错", stream, e);
            release(play, "点播出错", true);
        }
    }

    /** 上次没清理干净（平台重启、回调丢失）时同名的收流端口还在：关掉重开一次。 */
    private int openRtpServer(ForwardSettings f, GbMediaSettings g, String stream) {
        int tcpMode = g.transport() == GbMediaTarget.Transport.TCP_PASSIVE ? 1 : 0;
        try {
            return zlm.openRtpServer(f.apiUrl(), f.apiSecret(), g.app(), stream, tcpMode);
        } catch (BizException e) {
            log.info("国标点播 {}：开收流端口失败（{}），关掉残留的再试一次", stream, e.getMessage());
            closeRtpServer(f, g.app(), stream);
            return zlm.openRtpServer(f.apiUrl(), f.apiSecret(), g.app(), stream, tcpMode);
        }
    }

    /** 有人在看（on_play 放行）：持有期至少再延一个宽限期。 */
    public void readerSeen(String stream) {
        Play p = plays.get(stream);
        if (p != null) {
            p.until = later(p.until, clock.instant().plus(forward.get().grace()));
        }
    }

    /**
     * ZLMediaKit 报告没人看了（on_stream_none_reader）：宽限期后由巡检确认、释放。
     *
     * @return 是否是平台在点播的流（是就让 ZLMediaKit 先别关）
     */
    public boolean noReader(String stream) {
        Play p = plays.get(stream);
        if (p == null) {
            return false;
        }
        p.until = clock.instant().plus(forward.get().grace());
        return true;
    }

    /** ZLMediaKit 的收流端口超时（on_rtp_server_timeout）：设备没推或推断了。 */
    public void rtpTimeout(String stream) {
        Play p = plays.get(stream);
        if (p != null) {
            log.info("国标点播 {}：设备没有推流或推流中断（收流端口超时）", stream);
            release(p, "收流超时", true);
        }
    }

    /** 设备发来 BYE。 */
    public void deviceBye(String callId) {
        for (Play p : List.copyOf(plays.values())) {
            if (callId.equals(p.callId)) {
                release(p, "设备挂断", false);
            }
        }
    }

    /** 设备下线：它的点播都作废。 */
    public void deviceOffline(String deviceId) {
        for (Play p : List.copyOf(plays.values())) {
            if (p.deviceId.equals(deviceId)) {
                release(p, "设备离线", false);
            }
        }
    }

    /** on_publish 用：只有平台正在点播的流名允许推上来。 */
    public boolean expecting(String stream) {
        return plays.containsKey(stream);
    }

    public List<PlayView> plays() {
        return plays.values().stream()
                .map(p -> new PlayView(p.stream, p.deviceId, p.channelId, p.ssrc, p.port,
                        p.callId == null ? "STARTING" : "PLAYING", p.since, p.until))
                .sorted(Comparator.comparing(PlayView::since))
                .toList();
    }

    /** 巡检：到期的点播问过 ZLMediaKit 后顺延或释放。 */
    void sweep() {
        Instant now = clock.instant();
        List<Play> expired = new ArrayList<>();
        for (Play p : List.copyOf(plays.values())) {
            if (!now.isBefore(p.until)) {
                expired.add(p);
            }
        }
        if (expired.isEmpty()) {
            return;
        }
        ForwardSettings f = forward.get();
        String app = settings.get().app();
        Map<String, Integer> readers;
        try {
            readers = zlm.readers(f.apiUrl(), f.apiSecret(), app);
        } catch (BizException e) {
            log.warn("国标点播：查询 ZLMediaKit 观看人数失败，按没人看处理：{}", e.getMessage());
            readers = Map.of();
        }
        for (Play p : expired) {
            if (readers.getOrDefault(p.stream, 0) > 0) {
                p.until = now.plus(f.grace());
            } else {
                release(p, "没人观看", true);
            }
        }
    }

    private void safeSweep() {
        try {
            sweep();
        } catch (RuntimeException e) {
            log.error("国标点播巡检失败", e);
        }
    }

    private void release(Play p, String why, boolean bye) {
        if (!plays.remove(p.stream, p)) {
            return;
        }
        ssrcs.release(p.ssrc);
        String callId = p.callId;
        if (bye && callId != null) {
            signaling.bye(callId).whenComplete((v, e) -> {
                if (e != null) {
                    log.debug("国标点播 {} BYE 失败：{}", p.stream, e.getMessage());
                }
            });
        }
        if (p.port > 0) {
            closeRtpServer(forward.get(), settings.get().app(), p.stream);
        }
        log.info("国标点播：结束 {}（{}）", p.stream, why);
    }

    private void closeRtpServer(ForwardSettings f, String app, String stream) {
        try {
            zlm.closeRtpServer(f.apiUrl(), f.apiSecret(), app, stream);
        } catch (BizException e) {
            log.info("国标点播 {}：关闭收流端口失败：{}", stream, e.getMessage());
        }
    }

    private static Instant later(Instant a, Instant b) {
        return a.isAfter(b) ? a : b;
    }
}

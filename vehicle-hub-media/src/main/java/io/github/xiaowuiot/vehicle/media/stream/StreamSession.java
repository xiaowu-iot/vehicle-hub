package io.github.xiaowuiot.vehicle.media.stream;

import io.github.xiaowuiot.protocol.jt1078.media.MediaStream;
import io.github.xiaowuiot.vehicle.core.command.CommandReply;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 平台视角的一路流：用途、阶段、观看人数，以及协议库里真正收帧和分发的 {@link MediaStream}。
 * <p>
 * 阶段、人数、空闲起点由 {@link StreamManager} 在它的锁里改；这里的字段都是 volatile，列表展示无锁读取。
 */
public final class StreamSession {

    /** 码率、帧率的平滑系数：一秒采样一次，取约 3 秒的滑动平均，页面上不会跳来跳去。 */
    private static final double SMOOTHING = 0.35;

    private final StreamSpec spec;
    private final MediaStream media;
    private final Instant createdAt;
    private final CompletableFuture<CommandReply> started = new CompletableFuture<>();
    private final AtomicInteger listeners = new AtomicInteger();

    private volatile StreamPhase phase;
    private volatile int viewers;
    private volatile Instant idleSince;

    private volatile double bitrate;
    private volatile double frameRate;
    private long sampledBytes;
    private long sampledFrames;
    private Instant sampledAt;

    StreamSession(StreamSpec spec, Instant now) {
        this.spec = spec;
        this.media = new MediaStream(spec.streamId().toString());
        this.createdAt = now;
        this.phase = new StreamPhase.Requesting(now);
        this.idleSince = now;
        this.sampledAt = now;
    }

    public StreamId id() {
        return spec.streamId();
    }

    public StreamSpec spec() {
        return spec;
    }

    public MediaStream media() {
        return media;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public StreamPhase phase() {
        return phase;
    }

    public int viewers() {
        return viewers;
    }

    public int listeners() {
        return listeners.get();
    }

    /** 开流指令的应答；终端拒绝、不在线、超时时异常完成。 */
    public CompletableFuture<CommandReply> started() {
        return started;
    }

    public boolean closed() {
        return phase instanceof StreamPhase.Closed;
    }

    public boolean publishing() {
        return phase instanceof StreamPhase.Publishing;
    }

    public Optional<Publisher> publisher() {
        return phase instanceof StreamPhase.Publishing p ? Optional.of(p.publisher()) : Optional.empty();
    }

    /** 入流视频码率，bit/s。 */
    public double bitrate() {
        return bitrate;
    }

    public double frameRate() {
        return frameRate;
    }

    // ---------------- 以下只由 StreamManager 调用 ----------------

    void phase(StreamPhase phase) {
        this.phase = phase;
        // 流不经过协议库的 StreamHub，推流状态由这里同步给 MediaStream，读它的组件看到的才是真实状态
        media.setPublishing(phase instanceof StreamPhase.Publishing);
    }

    void viewerJoined() {
        viewers++;
        idleSince = null;
    }

    void viewerLeft(Instant now) {
        if (viewers > 0 && --viewers == 0) {
            idleSince = now;
        }
    }

    Instant idleSince() {
        return idleSince;
    }

    AtomicInteger listenerCount() {
        return listeners;
    }

    /** 采样码率和帧率。只在巡检线程里调用，不需要同步。 */
    void sample(Instant now) {
        long millis = Duration.between(sampledAt, now).toMillis();
        if (millis < 500) {
            return;
        }
        long bytes = media.bytesIn();
        long frames = media.frames();
        double bps = (bytes - sampledBytes) * 8_000.0 / millis;
        double fps = (frames - sampledFrames) * 1_000.0 / millis;
        bitrate = bitrate == 0 ? bps : bitrate + SMOOTHING * (bps - bitrate);
        frameRate = frameRate == 0 ? fps : frameRate + SMOOTHING * (fps - frameRate);
        sampledBytes = bytes;
        sampledFrames = frames;
        sampledAt = now;
    }

    @Override
    public String toString() {
        return id() + "[" + spec.purpose() + "，" + phase.label() + "，" + viewers + " 人]";
    }
}

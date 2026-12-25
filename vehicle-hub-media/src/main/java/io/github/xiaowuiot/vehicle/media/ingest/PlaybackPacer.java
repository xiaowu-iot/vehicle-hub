package io.github.xiaowuiot.vehicle.media.ingest;

import io.github.xiaowuiot.vehicle.media.stream.PlaybackPace;

/**
 * 回放按录像时间收流：很多终端把录像一股脑推上来，比正常播放快好几倍，播放器为了追最新画面会不停往前跳，看起来像快放。
 * 这里比较帧时间戳和实际经过的时间，超前太多就让调用方停一会儿再读，TCP 会把终端的发送压下来。
 * <p>
 * 不是线程安全的，只在连接的 IO 线程上用。时间单位都是毫秒。
 */
final class PlaybackPacer {

    /** 允许超前多少。要小于播放器追最新画面的阈值（网页上是 1.5 秒） */
    static final long LEAD = 500;
    /** 相邻两帧差这么多算时间戳跳变（拖动、换了一段录像、时间戳单位不对），从新位置重新算 */
    static final long MAX_STEP = 3000;
    /** 有 B 帧时显示时间会往回走一点，这个范围内不算跳变 */
    static final long MAX_REORDER = 1000;
    /** 拖动、恢复正常速度后，最多用多久收完之前的旧画面 */
    static final long DRAIN = 2000;

    private PlaybackPace pace;
    private boolean video;
    private boolean based;
    private long baseTimestamp;
    private long baseAt;
    private long maxTimestamp;
    private boolean draining;
    private long drainStart;

    private long firstAt;
    private long lastAt;
    private long frames;
    private long recorded;
    private long held;

    PlaybackPacer(PlaybackPace pace) {
        this.pace = pace;
    }

    void pace(PlaybackPace next, long now) {
        draining = next == PlaybackPace.SEEKING || (next == PlaybackPace.NORMAL && pace == PlaybackPace.UNPACED);
        drainStart = now;
        pace = next == PlaybackPace.SEEKING ? PlaybackPace.NORMAL : next;
    }

    /**
     * 收到一帧。
     *
     * @param isVideo 有视频时只看视频的时间戳，音频的起点可能不一样；只有音频的回放才按音频算
     * @return 要停多久再读，0 表示不用停
     */
    long onFrame(boolean isVideo, long timestamp, long now) {
        if (!isVideo && video) {
            return 0;
        }
        if (isVideo && !video) {
            video = true;
            based = false;
        }
        if (frames++ == 0) {
            firstAt = now;
        }
        lastAt = now;
        long step = timestamp - maxTimestamp;
        if (!based || step > MAX_STEP || step < -MAX_REORDER) {
            draining = false;
            rebase(timestamp, now);
            return 0;
        }
        if (step <= 0) {
            return 0;
        }
        maxTimestamp = timestamp;
        recorded += step;
        if (draining && now - drainStart >= DRAIN) {
            draining = false;
        }
        long ahead = (timestamp - baseTimestamp) - (now - baseAt);
        if (pace != PlaybackPace.NORMAL || draining || ahead < 0) {
            // 落后（网络卡顿、刚恢复）时从现在重新算，不让后面的画面为了追时间一下子涌过来
            rebase(timestamp, now);
            return 0;
        }
        if (ahead <= LEAD) {
            return 0;
        }
        long wait = ahead - LEAD / 2;
        held += wait;
        return wait;
    }

    private void rebase(long timestamp, long now) {
        based = true;
        baseTimestamp = timestamp;
        maxTimestamp = timestamp;
        baseAt = now;
    }

    /** 排查播放快慢用：录像时长和实际用时差很多说明时间戳不对，限速等待很长说明终端发得比正常播放快。 */
    String summary() {
        return "%d 帧，录像 %.1f 秒，用时 %.1f 秒，限速等待 %.1f 秒"
                .formatted(frames, recorded / 1000.0, (lastAt - firstAt) / 1000.0, held / 1000.0);
    }
}

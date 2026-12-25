package io.github.xiaowuiot.vehicle.media.ingest;

import io.github.xiaowuiot.vehicle.media.stream.PlaybackPace;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 回放限速：时间都是传进去的，不用真等。 */
class PlaybackPacerTest {

    private final PlaybackPacer pacer = new PlaybackPacer(PlaybackPace.NORMAL);
    private long now = 10_000;
    private long timestamp = 1_700_000_000_000L;

    /** 每 40ms 一帧，终端瞬间发完，返回实际用时。 */
    private long push(int frames) {
        long from = now;
        for (int i = 0; i < frames; i++) {
            now += pacer.onFrame(true, timestamp, now);
            timestamp += 40;
        }
        return now - from;
    }

    @Test
    void burstIsSpreadOverRecordedTime() {
        assertThat(push(25 * 60)).as("60 秒录像").isBetween(59_000L, 60_100L);
    }

    @Test
    void realtimePushIsNeverHeld() {
        for (int i = 0; i < 1000; i++) {
            assertThat(pacer.onFrame(true, timestamp, now)).isZero();
            timestamp += 40;
            now += 40;
        }
    }

    @Test
    void doesNotRushAfterStall() {
        push(100);
        now += 10_000;
        assertThat(push(250)).as("卡顿 10 秒后，后面 10 秒录像照常按 10 秒放").isBetween(9_000L, 10_100L);
    }

    @Test
    void fastForwardIsNotHeld() {
        push(100);
        pacer.pace(PlaybackPace.UNPACED, now);
        assertThat(push(1000)).isZero();
    }

    @Test
    void seekDrainsOldFramesThenPacesFromNewPosition() {
        push(100);
        pacer.pace(PlaybackPace.SEEKING, now);
        assertThat(push(200)).as("拖动前发出来的旧画面").isZero();
        timestamp += 600_000;
        assertThat(push(250)).as("新位置").isBetween(9_000L, 10_100L);
        timestamp -= 300_000;
        assertThat(push(250)).as("往回拖").isBetween(9_000L, 10_100L);
    }

    @Test
    void unusableTimestampsAreNotHeld() {
        for (int i = 0; i < 500; i++) {
            assertThat(pacer.onFrame(true, 0, now)).as("时间戳一直是 0").isZero();
        }
        for (int i = 1; i < 500; i++) {
            assertThat(pacer.onFrame(true, i * 3600L, now)).as("90kHz 时间戳").isZero();
        }
    }

    @Test
    void audioClockIsIgnoredOnceVideoArrives() {
        pacer.onFrame(false, 5, now);
        push(1);
        for (int i = 0; i < 500; i++) {
            assertThat(pacer.onFrame(false, i * 40L, now)).isZero();
        }
        assertThat(push(250)).isBetween(9_000L, 10_100L);
    }
}

package io.github.xiaowuiot.vehicle.media.stream;

/** 回放时从推流连接收数据的快慢，跟着回放控制（0x9202）切换。 */
public enum PlaybackPace {
    /** 按录像时间收：终端发得再快，画面也按正常速度走 */
    NORMAL,
    /** 不限速：快进、快退、关键帧播放由终端决定快慢 */
    UNPACED,
    /** 暂停：先不收，恢复后从停下的地方接着放 */
    PAUSED,
    /** 拖动：尽快收完拖动前已经发出来的旧画面，再按录像时间收 */
    SEEKING
}

package io.github.xiaowuiot.vehicle.integration.forward;

import java.time.Instant;

/**
 * 一条 808 转发链路（一台终端 → 一个上游平台）的状态。
 *
 * @param forwarded 转发给上游的帧数
 * @param replayed  补传的位置数
 * @param dropped   丢弃数（上游不在线时的非位置消息、缓存溢出、坏帧）
 * @param commands  上游下发、转给终端的指令数
 * @param acked     上游应答数
 * @param cached    当前缓存的位置数
 * @param connects  建连次数
 */
public record ForwardLinkStatus(long targetId, String terminalId, String plateNo, State state, boolean authenticated,
                                Instant connectedAt, Instant onlineSince, long forwarded, long replayed, long dropped,
                                long commands, long acked, int cached, long connects, String lastError,
                                Instant lastErrorAt) {

    public enum State {
        /** 刚建立，还没开始连 */
        IDLE,
        CONNECTING,
        /** 已连上，正在注册（0x0100） */
        REGISTERING,
        /** 已连上，正在鉴权（0x0102） */
        AUTHENTICATING,
        /** 鉴权成功，正常转发 */
        ONLINE,
        /** 断开，等待重连 */
        BACKOFF,
        CLOSED
    }
}

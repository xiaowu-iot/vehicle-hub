package io.github.xiaowuiot.vehicle.media.stream;

/**
 * 流生命周期的扩展点（RTMP 转推、录制、集群里的流登记……）。回调在状态变化的线程上执行，可能是 Netty IO 线程，
 * 实现里不要阻塞；抛出的异常会被吞掉并记日志，不影响流本身。
 */
public interface StreamListener {

    /** 终端推上来了（含断线重连、换了推流连接）。 */
    default void onPublish(StreamSession session) {
    }

    default void onClosed(StreamSession session, CloseReason reason) {
    }
}

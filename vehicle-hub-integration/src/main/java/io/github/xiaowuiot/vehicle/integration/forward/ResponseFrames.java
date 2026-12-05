package io.github.xiaowuiot.vehicle.integration.forward;

import io.netty.util.concurrent.EventExecutor;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 终端应答原始帧的暂存，用来把「上游下发的指令」的专用应答（0x0201 位置查询应答、0x0104 参数应答……）原样回给上游。
 * <p>
 * 指令网关只告诉我们「终端回了 0x0201」，内容已经被转换成与协议无关的结构；要原样回给上游，得拿到那一帧原始报文。
 * 原始帧经事件总线异步到达，可能比网关的结果早也可能晚：先到的暂存，后到的唤醒等待者，等不到就退回通用应答。
 */
final class ResponseFrames {

    private record Frame(byte[] raw, Instant at) {
    }

    private record Waiter(Instant notBefore, CompletableFuture<Optional<byte[]>> future) {
    }

    /** 帧比指令结果早到时的容忍：两者时间戳来自不同地方，留一点余量。 */
    private static final Duration SKEW = Duration.ofSeconds(1);
    private static final Duration KEEP = Duration.ofSeconds(30);

    private final ReentrantLock lock = new ReentrantLock();
    private final Map<Integer, Frame> latest = new HashMap<>();
    private final Map<Integer, ArrayDeque<Waiter>> waiters = new HashMap<>();

    void offer(int msgId, byte[] raw, Instant at) {
        lock.lock();
        try {
            ArrayDeque<Waiter> q = waiters.get(msgId);
            while (q != null && !q.isEmpty()) {
                Waiter w = q.pollFirst();
                if (!w.future.isDone() && !at.isBefore(w.notBefore.minus(SKEW))) {
                    w.future.complete(Optional.of(raw));
                    return;
                }
            }
            latest.put(msgId, new Frame(raw, at));
            latest.values().removeIf(f -> f.at.isBefore(at.minus(KEEP)));
        } finally {
            lock.unlock();
        }
    }

    /**
     * 等一帧消息 ID 为 msgId、时间不早于 notBefore 的应答。
     *
     * @param timer 超时计时用的 Netty 执行器，不占线程
     */
    CompletableFuture<Optional<byte[]>> await(int msgId, Instant notBefore, Duration wait, EventExecutor timer) {
        lock.lock();
        try {
            Frame f = latest.get(msgId);
            if (f != null && !f.at.isBefore(notBefore.minus(SKEW))) {
                latest.remove(msgId);
                return CompletableFuture.completedFuture(Optional.of(f.raw));
            }
            CompletableFuture<Optional<byte[]>> future = new CompletableFuture<>();
            waiters.computeIfAbsent(msgId, k -> new ArrayDeque<>()).addLast(new Waiter(notBefore, future));
            timer.schedule(() -> {
                future.complete(Optional.empty());
                lock.lock();
                try {
                    ArrayDeque<Waiter> q = waiters.get(msgId);
                    if (q != null) {
                        q.removeIf(w -> w.future == future);
                    }
                } finally {
                    lock.unlock();
                }
            }, wait.toMillis(), TimeUnit.MILLISECONDS);
            return future;
        } finally {
            lock.unlock();
        }
    }
}

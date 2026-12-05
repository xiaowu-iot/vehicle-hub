package io.github.xiaowuiot.vehicle.integration.jt809.lower;

import io.github.xiaowuiot.vehicle.core.event.HubEvent;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/**
 * 等终端把照片传上来：上级要求拍照后，0x8801 的应答只说明终端收到了，照片要等 0x0801 多媒体上传完
 * （总线上的 {@code MediaReceived}）。按终端号 + 通道 + 时间对上。
 */
final class PhotoWaiters {

    private record Waiter(int channel, Instant notBefore, CompletableFuture<HubEvent.MediaReceived> future) {
    }

    /** 多媒体事件的时间和指令发出的时间来自不同的地方，留一点余量。 */
    private static final Duration SKEW = Duration.ofSeconds(2);

    private final Map<String, List<Waiter>> waiters = new ConcurrentHashMap<>();

    CompletableFuture<HubEvent.MediaReceived> await(String terminalId, int channel, Instant notBefore, Duration timeout) {
        CompletableFuture<HubEvent.MediaReceived> f = new CompletableFuture<HubEvent.MediaReceived>()
                .orTimeout(timeout.toMillis(), TimeUnit.MILLISECONDS);
        Waiter w = new Waiter(channel, notBefore, f);
        waiters.computeIfAbsent(terminalId, k -> new CopyOnWriteArrayList<>()).add(w);
        f.whenComplete((m, e) -> waiters.computeIfPresent(terminalId, (k, list) -> {
            list.remove(w);
            return list.isEmpty() ? null : list;
        }));
        return f;
    }

    void onMedia(HubEvent.MediaReceived m) {
        // 只认图片；镜头号 0 表示上级没指定，任何通道都算
        if (m.mediaType() != 0) {
            return;
        }
        List<Waiter> list = waiters.get(m.device().terminalId());
        if (list == null) {
            return;
        }
        for (Waiter w : list) {
            if ((w.channel == 0 || w.channel == m.channel()) && !m.occurredAt().isBefore(w.notBefore.minus(SKEW))
                    && w.future.complete(m)) {
                return;
            }
        }
    }
}

package io.github.xiaowuiot.vehicle.media;

import io.github.xiaowuiot.vehicle.media.ingest.IngestServer;
import io.github.xiaowuiot.vehicle.media.stream.StreamManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 媒体服务的启停。
 * <p>
 * 阶段取默认值（最晚启动、最早停止）：停机时先于 Web 容器的优雅停机执行——先关掉所有流、通知终端停推，
 * 不限时的 FLV 响应随之结束，Web 容器就不用干等它们超时；指令网关此时也还在，停推指令发得出去。
 */
@Slf4j
@RequiredArgsConstructor
class MediaLifecycle implements SmartLifecycle {

    private final StreamManager streams;
    private final IngestServer ingest;
    private ScheduledExecutorService sweeper;
    private volatile boolean running;

    @Override
    public void start() {
        try {
            ingest.start();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("1078 收流服务启动被中断", e);
        }
        sweeper = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("vh-media-sweeper").factory());
        sweeper.scheduleWithFixedDelay(this::sweep, 1, 1, TimeUnit.SECONDS);
        running = true;
    }

    /** 定时任务抛出异常后就不会再执行，必须兜住。 */
    private void sweep() {
        try {
            streams.sweep();
        } catch (RuntimeException e) {
            log.error("媒体流巡检失败", e);
        }
    }

    @Override
    public void stop() {
        running = false;
        streams.shutdown();
        if (sweeper != null) {
            sweeper.shutdownNow();
        }
        ingest.stop();
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}

package io.github.xiaowuiot.vehicle.integration.support;

import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * 互联模块的后台任务：Netty IO 线程里收到的请求（查岗、拍照、上游指令）要查库、等终端应答，
 * 一律转到虚拟线程里做，绝不在 IO 线程上阻塞。
 * <p>
 * 故意不暴露成 {@code Executor} 类型的 Bean：那样会让 Spring Boot 的默认任务执行器失效，影响别的模块。
 */
@Slf4j
public final class IntegrationTasks implements AutoCloseable {

    private final ExecutorService virtual = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("vh-integration-", 0).factory());
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("vh-integration-timer").daemon().factory());

    /** 在虚拟线程里执行，异常只记日志，不会悄悄吞掉。 */
    public void run(String what, Runnable task) {
        virtual.execute(() -> {
            try {
                task.run();
            } catch (RuntimeException e) {
                log.error("{}失败", what, e);
            }
        });
    }

    /** 定时触发，到点后在虚拟线程里执行（定时线程只负责计时）。 */
    public ScheduledFuture<?> schedule(String what, Duration delay, Runnable task) {
        return timer.schedule(() -> run(what, task), Math.max(0, delay.toMillis()), TimeUnit.MILLISECONDS);
    }

    @Override
    public void close() {
        timer.shutdownNow();
        virtual.shutdown();
        try {
            if (!virtual.awaitTermination(5, TimeUnit.SECONDS)) {
                virtual.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            virtual.shutdownNow();
        }
    }
}

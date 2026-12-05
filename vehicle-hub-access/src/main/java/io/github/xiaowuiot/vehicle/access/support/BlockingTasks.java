package io.github.xiaowuiot.vehicle.access.support;

import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * 把阻塞 IO（写文件存储）从 Netty IO 线程挪到虚拟线程上执行，并限制并发。
 * <p>
 * 为什么用信号量而不是有界队列：虚拟线程本身不占池，真正要限制的是同时压在存储上的写入数。
 * 超过上限时立即失败而不是排队——上行链路里失败意味着不回应答，终端过一会儿会重传，
 * 比在内存里无限堆积几十 MB 的图片、视频安全得多。
 */
@Slf4j
public final class BlockingTasks implements AutoCloseable {

    private final ExecutorService executor;
    private final Semaphore permits;

    public BlockingTasks(String name, int concurrency) {
        this.executor = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name(name + "-", 0).factory());
        this.permits = new Semaphore(Math.max(1, concurrency));
    }

    /**
     * 提交一个阻塞任务。并发已满或已关闭时返回失败的 future，不抛异常。
     */
    public <T> CompletableFuture<T> submit(Callable<T> task) {
        if (!permits.tryAcquire()) {
            return CompletableFuture.failedFuture(new RejectedExecutionException("阻塞任务并发已满"));
        }
        try {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    return task.call();
                } catch (Exception e) {
                    throw new CompletionException(e);
                } finally {
                    permits.release();
                }
            }, executor);
        } catch (RejectedExecutionException e) {
            permits.release();
            return CompletableFuture.failedFuture(e);
        }
    }

    /** 当前可用的并发数，监控用。 */
    public int available() {
        return permits.availablePermits();
    }

    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(Duration.ofSeconds(10).toMillis(), TimeUnit.MILLISECONDS)) {
                log.warn("阻塞任务 10 秒内没有全部完成，强制结束");
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
    }
}

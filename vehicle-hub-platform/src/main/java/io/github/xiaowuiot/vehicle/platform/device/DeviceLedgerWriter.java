package io.github.xiaowuiot.vehicle.platform.device;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 接入链路触发的台账写入（注册建档、保存鉴权码、更新固件版本）：单线程按顺序在后台事务里执行，
 * 调用方（可能是 Netty IO 线程）只入队、立即返回。队列有界，满了丢弃并告警——这些写入丢了终端下次连上还会再触发。
 */
@Slf4j
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
public class DeviceLedgerWriter {

    private final TransactionTemplate tx;
    private final ThreadPoolExecutor executor;

    public DeviceLedgerWriter(TransactionTemplate tx) {
        this.tx = tx;
        this.executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(10_000),
                Thread.ofVirtual().name("vh-ledger-writer").factory(),
                (task, pool) -> log.warn("台账写入队列已满，丢弃一个写入任务"));
    }

    public void submit(String what, Runnable work) {
        executor.execute(() -> {
            try {
                tx.executeWithoutResult(status -> work.run());
            } catch (RuntimeException e) {
                log.warn("台账后台写入失败（{}）：{}", what, e.toString());
            }
        });
    }

    /** 测试和停机时等待队列写完。 */
    public boolean awaitIdle(long timeoutMillis) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (System.currentTimeMillis() < deadline) {
            if (executor.getQueue().isEmpty() && executor.getActiveCount() == 0) {
                return true;
            }
            Thread.sleep(10);
        }
        return false;
    }

    @PreDestroy
    void shutdown() throws InterruptedException {
        executor.shutdown();
        if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
            log.warn("台账写入队列关闭超时，剩余 {} 个任务未执行", executor.getQueue().size());
            executor.shutdownNow();
        }
    }
}

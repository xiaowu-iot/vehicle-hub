package io.github.xiaowuiot.vehicle.platform.ota;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.command.CommandGateway;
import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.storage.FileStore;
import io.github.xiaowuiot.vehicle.platform.PlatformProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * 升级任务的执行：每个任务一个虚拟线程调度，按任务的并发数用信号量限流，逐台下发 0x8108 并等终端应答。
 * <p>
 * 升级包每个任务只从 FileStore 读一次、校验一次摘要；取消只是打标记，正在下发的那几台发完为止，排队的不再发。
 * 平台重启后，上次没跑完的任务（含「下发中」的条目）自动接着跑。
 */
@Slf4j
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
public class UpgradeRunner {

    private final ObjectProvider<CommandGateway> gateways;
    private final FileStore files;
    private final FirmwarePackageRepository packages;
    private final UpgradeTaskRepository tasks;
    private final UpgradeTaskItemRepository items;
    private final TransactionTemplate tx;
    private final PlatformProperties props;
    private final Clock clock;
    private final Map<Long, AtomicBoolean> running = new ConcurrentHashMap<>();

    public UpgradeRunner(ObjectProvider<CommandGateway> gateways, FileStore files, FirmwarePackageRepository packages,
                         UpgradeTaskRepository tasks, UpgradeTaskItemRepository items, TransactionTemplate tx,
                         PlatformProperties props, Clock clock) {
        this.gateways = gateways;
        this.files = files;
        this.packages = packages;
        this.tasks = tasks;
        this.items = items;
        this.tx = tx;
        this.props = props;
        this.clock = clock;
    }

    public boolean isRunning(long taskId) {
        return running.containsKey(taskId);
    }

    /** 启动任务（已在跑则忽略）。 */
    public void start(long taskId) {
        AtomicBoolean cancelled = new AtomicBoolean();
        if (running.putIfAbsent(taskId, cancelled) != null) {
            return;
        }
        Thread.ofVirtual().name("vh-ota-" + taskId).start(() -> {
            try {
                run(taskId, cancelled);
            } catch (RuntimeException e) {
                log.error("升级任务 {} 执行出错", taskId, e);
            } finally {
                running.remove(taskId);
            }
        });
    }

    /** @return 任务正在跑（已打取消标记，跑完手上的就停） */
    public boolean cancel(long taskId) {
        AtomicBoolean flag = running.get(taskId);
        if (flag != null) {
            flag.set(true);
            return true;
        }
        return false;
    }

    void run(long taskId, AtomicBoolean cancelled) {
        UpgradeTask task = tasks.findById(taskId).orElse(null);
        if (task == null || task.getStatus() != UpgradeTask.Status.RUNNING) {
            return;
        }
        FirmwarePackage pkg = packages.findById(task.getPackageId()).orElse(null);
        byte[] firmware;
        try {
            firmware = pkg == null ? null : load(pkg);
        } catch (IOException | IllegalStateException e) {
            log.warn("升级任务 {} 读取升级包失败：{}", taskId, e.getMessage());
            firmware = null;
        }
        if (firmware == null) {
            failAll(taskId, Messages.get("platform.ota.packageMissing"));
            finish(taskId, false);
            return;
        }
        CommandGateway gateway = gateways.getIfAvailable();
        if (gateway == null) {
            failAll(taskId, Messages.get("platform.ota.gatewayUnavailable"));
            finish(taskId, false);
            return;
        }
        DeviceCommand.Upgrade command = new DeviceCommand.Upgrade(pkg.getUpgradeType(), pkg.getMakerId(),
                pkg.getFirmwareVersion(), firmware);
        Duration timeout = props.getOta().getCommandTimeout();
        Semaphore permits = new Semaphore(Math.max(1, task.getConcurrency()));
        List<UpgradeTaskItem> queue = items.findByTaskIdAndStatus(taskId, UpgradeTaskItem.Status.WAITING);
        log.info("升级任务 {} 开始：{} 台待下发，并发 {}", taskId, queue.size(), task.getConcurrency());
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (UpgradeTaskItem item : queue) {
                if (cancelled.get()) {
                    break;
                }
                permits.acquireUninterruptibly();
                if (cancelled.get()) {
                    permits.release();
                    break;
                }
                pool.execute(() -> {
                    try {
                        sendOne(gateway, item.getId(), item.getTerminalId(), command, timeout);
                    } finally {
                        permits.release();
                    }
                });
            }
        }
        finish(taskId, cancelled.get());
    }

    private void sendOne(CommandGateway gateway, long itemId, String terminalId, DeviceCommand.Upgrade command,
                         Duration timeout) {
        update(itemId, i -> {
            i.setStatus(UpgradeTaskItem.Status.SENDING);
            i.setAttempts(i.getAttempts() + 1);
            i.setSentAt(clock.instant());
            i.setError(null);
        });
        UpgradeTaskItem.Status status;
        String error = null;
        try {
            CommandReply reply = gateway.send(terminalId, command, timeout)
                    .get(timeout.toMillis() + 5000, TimeUnit.MILLISECONDS);
            status = reply.success() ? UpgradeTaskItem.Status.SUCCESS : UpgradeTaskItem.Status.FAILED;
            if (!reply.success()) {
                error = Messages.get("platform.ota.terminalReply", reply.status());
            }
        } catch (ExecutionException | CompletionException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            boolean offline = cause instanceof BizException b && b.getError() == CommonError.DEVICE_OFFLINE;
            status = offline ? UpgradeTaskItem.Status.OFFLINE : UpgradeTaskItem.Status.FAILED;
            error = cause instanceof BizException b ? b.getMessage() : cause.getClass().getSimpleName();
        } catch (TimeoutException e) {
            status = UpgradeTaskItem.Status.FAILED;
            error = Messages.get("platform.ota.replyTimeout");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            status = UpgradeTaskItem.Status.WAITING;
        } catch (RuntimeException e) {
            status = UpgradeTaskItem.Status.FAILED;
            error = e instanceof BizException b ? b.getMessage() : e.getClass().getSimpleName();
        }
        UpgradeTaskItem.Status finalStatus = status;
        String finalError = error;
        update(itemId, i -> {
            // 终端可能在通用应答之后立刻发 0x0108，升级结果已经由 UpgradeResultListener 记上了，不能被覆盖回去
            if (i.getStatus() != UpgradeTaskItem.Status.SENDING) {
                return;
            }
            i.setStatus(finalStatus);
            i.setError(finalError);
            i.setFinishedAt(finalStatus == UpgradeTaskItem.Status.WAITING ? null : clock.instant());
        });
    }

    private void update(long itemId, Consumer<UpgradeTaskItem> change) {
        try {
            tx.executeWithoutResult(s -> items.findById(itemId).ifPresent(change));
        } catch (RuntimeException e) {
            log.warn("更新升级明细 {} 失败：{}", itemId, e.toString());
        }
    }

    private void failAll(long taskId, String reason) {
        tx.executeWithoutResult(s -> items.findByTaskIdAndStatus(taskId, UpgradeTaskItem.Status.WAITING).forEach(i -> {
            i.setStatus(UpgradeTaskItem.Status.FAILED);
            i.setError(reason);
            i.setFinishedAt(clock.instant());
        }));
    }

    /** 收尾：统计结果，排队中没发的（取消时）标为已取消。 */
    private void finish(long taskId, boolean cancelled) {
        tx.executeWithoutResult(s -> tasks.findById(taskId).ifPresent(t -> {
            if (cancelled || t.getStatus() == UpgradeTask.Status.CANCELLED) {
                items.moveStatus(taskId, List.of(UpgradeTaskItem.Status.WAITING), UpgradeTaskItem.Status.CANCELLED);
                t.setStatus(UpgradeTask.Status.CANCELLED);
            } else {
                t.setStatus(UpgradeTask.Status.COMPLETED);
            }
            int ok = 0;
            int bad = 0;
            for (Object[] row : items.countByStatus(taskId)) {
                UpgradeTaskItem.Status st = (UpgradeTaskItem.Status) row[0];
                int n = ((Number) row[1]).intValue();
                if (st == UpgradeTaskItem.Status.SUCCESS || st == UpgradeTaskItem.Status.UPGRADED) {
                    ok += n;
                } else if (st.retryable()) {
                    bad += n;
                }
            }
            t.setSucceeded(ok);
            t.setFailed(bad);
            t.setFinishedAt(clock.instant());
        }));
        log.info("升级任务 {} 结束{}", taskId, cancelled ? "（已取消）" : "");
    }

    /** 读出升级包并核对 SHA-256：存储里的文件被换掉或损坏时不下发。 */
    byte[] load(FirmwarePackage pkg) throws IOException {
        try (InputStream in = files.open(pkg.getFileKey()).orElseThrow(() -> new IOException("文件不存在"))) {
            byte[] data = in.readAllBytes();
            if (!sha256(data).equalsIgnoreCase(pkg.getSha256())) {
                throw new IllegalStateException("升级包摘要不一致");
            }
            return data;
        }
    }

    static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 重启后接着跑：「下发中」的条目当时没等到应答，重新排队。 */
    @EventListener(ApplicationReadyEvent.class)
    public void resume() {
        try {
            for (UpgradeTask t : tasks.findByStatus(UpgradeTask.Status.RUNNING)) {
                tx.executeWithoutResult(s -> items.moveStatus(t.getId(), List.of(UpgradeTaskItem.Status.SENDING),
                        UpgradeTaskItem.Status.WAITING));
                start(t.getId());
            }
        } catch (RuntimeException e) {
            log.warn("恢复升级任务失败：{}", e.toString());
        }
    }
}

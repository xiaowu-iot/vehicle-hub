package io.github.xiaowuiot.vehicle.platform.ota;

import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 终端升级结果（0x0108）→ 升级明细的最终状态。
 * <p>
 * 0x8108 的通用应答只说明终端收到了升级包（明细记为 {@code SUCCESS}），真正的结果要等终端写完固件、重启后
 * 发 0x0108，接入层把它作为对 0x8108 的应答发布（{@code CommandReplied}，应答消息 0x0108）。
 * 这里把它对到这台终端最近一次已下发的明细上：成功记 {@code UPGRADED}，失败、取消记 {@code FAILED}（可以重试）。
 */
@Slf4j
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class UpgradeResultListener implements SmartLifecycle {

    /** 0x8108 下发终端升级包、0x0108 终端升级结果通知（平台不依赖协议库，消息 ID 写在这里）。 */
    static final int UPGRADE_PACKAGE = 0x8108;
    static final int UPGRADE_RESULT = 0x0108;
    /** 0x0108 的升级结果：1 失败 2 取消（0 成功）。 */
    static final int RESULT_CANCELLED = 2;

    private final EventBus bus;
    private final UpgradeTaskItemRepository items;
    private final TransactionTemplate tx;
    private final Clock clock;
    private volatile EventBus.Subscription subscription;

    void onEvent(HubEvent event) {
        if (event instanceof HubEvent.CommandReplied c && c.reply().requestMessageId() == UPGRADE_PACKAGE
                && c.reply().replyMessageId() == UPGRADE_RESULT) {
            apply(c.device().terminalId(), c.reply());
        }
    }

    void apply(String terminalId, CommandReply reply) {
        tx.executeWithoutResult(s -> items.findFirstByTerminalIdAndStatusInOrderByIdDesc(terminalId,
                List.of(UpgradeTaskItem.Status.SENDING, UpgradeTaskItem.Status.SUCCESS)).ifPresentOrElse(item -> {
            if (reply.success()) {
                item.setStatus(UpgradeTaskItem.Status.UPGRADED);
                item.setError(null);
            } else {
                item.setStatus(UpgradeTaskItem.Status.FAILED);
                item.setError(Messages.get(resultCode(reply) == RESULT_CANCELLED
                        ? "platform.ota.upgradeCancelled" : "platform.ota.upgradeFailed"));
            }
            item.setFinishedAt(clock.instant());
            log.info("终端 {} 报告升级结果：{}（升级任务 {}）", terminalId, reply.status(), item.getTaskId());
        }, () -> log.debug("终端 {} 报告升级结果 {}，没有对应的升级任务", terminalId, reply.status())));
    }

    private static int resultCode(CommandReply reply) {
        return reply.body() instanceof Map<?, ?> m && m.get("result") instanceof Number n ? n.intValue() : -1;
    }

    @Override
    public void start() {
        subscription = bus.subscribe(new EventBus.Spec("platform-ota-result", Set.of(EventType.COMMAND_REPLY), 1_000,
                EventBus.Overflow.DROP_OLDEST, 1, 1), this::onEvent);
    }

    @Override
    public void stop() {
        EventBus.Subscription s = subscription;
        subscription = null;
        if (s != null) {
            s.close(Duration.ofSeconds(2));
        }
    }

    @Override
    public boolean isRunning() {
        return subscription != null;
    }
}

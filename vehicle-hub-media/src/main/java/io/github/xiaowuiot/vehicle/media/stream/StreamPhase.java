package io.github.xiaowuiot.vehicle.media.stream;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;

import java.time.Instant;

/**
 * 一路流的阶段。
 * <pre>
 * Requesting ──终端应答──▶ Awaiting ──推上来──▶ Publishing ──推流断开（实时、有人看）──▶ Awaiting(reconnect)
 *     │                       │                    │
 *     └──推上来（应答前就推的终端）──────────────────▶│
 * 任一阶段 ──没人看超过宽限期 / 等推流超时 / 回放放完 / 手动结束──▶ Closed
 * </pre>
 */
public sealed interface StreamPhase {

    /** 进入这个阶段的时间。 */
    Instant since();

    /** 已下发开流指令，等终端应答。 */
    record Requesting(Instant since) implements StreamPhase {
    }

    /**
     * 等终端推流。
     *
     * @param reconnect true 表示推过流、连接断了在等重连
     */
    record Awaiting(Instant since, boolean reconnect) implements StreamPhase {
    }

    record Publishing(Instant since, Publisher publisher) implements StreamPhase {
    }

    record Closed(Instant since, CloseReason reason) implements StreamPhase {
    }

    default boolean waitingForPublisher() {
        return this instanceof Requesting || this instanceof Awaiting;
    }

    default String label() {
        return switch (this) {
            case Requesting r -> Messages.get("media.phase.requesting");
            case Awaiting a -> Messages.get(a.reconnect() ? "media.phase.reconnecting" : "media.phase.awaiting");
            case Publishing p -> Messages.get("media.phase.publishing");
            case Closed c -> Messages.get("media.phase.closed", c.reason().label());
        };
    }
}

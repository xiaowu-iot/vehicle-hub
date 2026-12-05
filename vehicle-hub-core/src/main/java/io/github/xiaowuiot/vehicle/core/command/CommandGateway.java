package io.github.xiaowuiot.vehicle.core.command;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;

/**
 * 指令网关：把与协议无关的指令送到终端并等应答。
 * <p>
 * 单机实现直接写到本节点的连接；集群实现先查终端在哪个节点再转发。返回的 future：
 * <ul>
 *   <li>终端不在线：以 {@code BizException(DEVICE_OFFLINE)} 失败</li>
 *   <li>超时：以 {@code BizException(COMMAND_TIMEOUT)} 失败</li>
 *   <li>终端应答失败 / 不支持：正常完成，{@link CommandReply#status()} 表示结果</li>
 * </ul>
 */
public interface CommandGateway {

    Duration DEFAULT_TIMEOUT = Duration.ofSeconds(10);

    CompletableFuture<CommandReply> send(String terminalId, DeviceCommand command, Duration timeout);

    default CompletableFuture<CommandReply> send(String terminalId, DeviceCommand command) {
        return send(terminalId, command, DEFAULT_TIMEOUT);
    }

    /** 只发不等应答（例如 0x9102 关流）。终端不在线返回 false。 */
    boolean sendOnly(String terminalId, DeviceCommand command);
}

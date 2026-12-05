package io.github.xiaowuiot.vehicle.access.command;

import io.github.xiaowuiot.vehicle.core.command.CommandGateway;
import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;

/**
 * 808 接入关闭（{@code vh.access.jt808.enabled=false}）时的兜底网关：所有终端都视为不在线。
 * 让依赖指令网关的模块照常启动，调用时得到明确的错误码而不是空指针。
 */
public class OfflineCommandGateway implements CommandGateway {

    @Override
    public CompletableFuture<CommandReply> send(String terminalId, DeviceCommand command, Duration timeout) {
        return CompletableFuture.failedFuture(
                BizException.i18n(CommonError.DEVICE_OFFLINE, "access.command.offlineDisabled", terminalId));
    }

    @Override
    public boolean sendOnly(String terminalId, DeviceCommand command) {
        return false;
    }
}

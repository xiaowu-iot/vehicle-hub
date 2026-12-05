package io.github.xiaowuiot.vehicle.ai.tool;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.agent.ActionOutcome;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.platform.command.CommandService;

/**
 * 指令类写工具共用：确认后经平台的 {@link CommandService} 下发（会落指令记录、按确认人身份查数据权限）。
 */
final class CommandTools {

    private CommandTools() {
    }

    static ActionOutcome send(CommandService commands, String terminalId, DeviceCommand command) {
        try {
            CommandService.CommandView view = commands.send(new CommandService.SendRequest(terminalId, null, command, null, false));
            return view.success() ? ActionOutcome.ok(Messages.get("ai.cmd.ok", String.valueOf(view.id())), view)
                    : new ActionOutcome(false, view.error() == null ? Messages.get("ai.cmd.fail", String.valueOf(view.status())) : Messages.get("ai.cmd.failDetail", String.valueOf(view.status()), view.error()), view);
        } catch (BizException e) {
            return ActionOutcome.failed(e.getMessage());
        }
    }
}

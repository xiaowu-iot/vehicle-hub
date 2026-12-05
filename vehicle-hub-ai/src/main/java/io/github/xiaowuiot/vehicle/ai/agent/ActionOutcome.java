package io.github.xiaowuiot.vehicle.ai.agent;

/**
 * 待确认动作执行后的结果。
 *
 * @param data 执行结果的数据（指令应答、新建的订阅……），可以为空
 */
public record ActionOutcome(boolean success, String message, Object data) {

    public static ActionOutcome ok(String message, Object data) {
        return new ActionOutcome(true, message, data);
    }

    public static ActionOutcome failed(String message) {
        return new ActionOutcome(false, message, null);
    }
}

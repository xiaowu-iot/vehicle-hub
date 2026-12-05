package io.github.xiaowuiot.vehicle.platform.alarm;

/**
 * 报警规则或车辆限速变了（Spring 应用事件，事务提交后处理）：规则簿重新编译，引擎下一个点就按新规则判断。
 */
public record RulesChanged(String reason) {
}

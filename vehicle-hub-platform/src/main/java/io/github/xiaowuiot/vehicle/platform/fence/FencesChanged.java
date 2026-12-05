package io.github.xiaowuiot.vehicle.platform.fence;

/**
 * 围栏增删改（Spring 应用事件，事务提交后处理）：报警规则据此重新编译。
 */
public record FencesChanged(long fenceId) {
}

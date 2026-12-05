package io.github.xiaowuiot.vehicle.platform.openapi;

/**
 * 开放令牌的权限。
 */
public enum OpenScope {
    /** 只读：车辆、状态、位置、轨迹、报警 */
    READ_ONLY,
    /** 只读 + 下发指令 */
    COMMAND
}

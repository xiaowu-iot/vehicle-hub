package io.github.xiaowuiot.vehicle.platform.device;

/**
 * 未登记终端发起注册（0x0100）时的处理策略。
 */
public enum RegistrationPolicy {
    /** 按注册信息自动建终端和车辆，挂到默认组织（开箱即用，适合测试、小规模） */
    AUTO,
    /** 进待审核列表，管理员通过前一直回注册失败 */
    REVIEW,
    /** 直接拒绝，只认台账里录好的终端 */
    REJECT
}

package io.github.xiaowuiot.vehicle.platform.org;

/**
 * 删除组织前的引用检查。用户、车辆、终端各自注册一个；以后加了挂在组织下的数据（围栏、规则……）再加一个实现即可。
 */
public interface OrgReferenceCheck {

    /** 被引用时的说明，如「用户」「车辆」。 */
    String label();

    boolean referenced(long orgId);
}

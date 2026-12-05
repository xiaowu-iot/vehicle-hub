package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.platform.common.Schedule;
import io.github.xiaowuiot.vehicle.platform.common.TargetScope;

/**
 * 编译后的规则：参数已反序列化、生效范围已展开到全部下级组织。不可变，热更新时整体替换。
 *
 * @param level 报警级别，0 表示用报警类型的默认级别
 */
public record CompiledRule(long id, String name, int level, RuleParams params, Schedule schedule, TargetScope scope) {

    int levelOr(int defaultLevel) {
        return level > 0 ? level : defaultLevel;
    }
}

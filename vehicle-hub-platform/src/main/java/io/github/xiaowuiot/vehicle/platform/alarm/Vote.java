package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.platform.alarm.AlarmCatalog.AlarmType;

/**
 * 规则对一个报警键的判断结果。没投票的键表示条件不成立——引擎据此结束它，规则被删、停用、过了时段也一样自然结束。
 * <p>
 * 多条规则产生同一个键（两条限速不同的超速规则）时合并：有一条要报就报（取最高级别），否则有一条要保持就保持。
 */
sealed interface Vote {

    /** 条件成立：没开着就产生，开着就更新。 */
    record Raise(AlarmType type, int level, String detail, Long ruleId, Long fenceId) implements Vote {
    }

    /** 处于回差区间：开着就保持，没开着也不产生。 */
    record Hold() implements Vote {
    }

    Hold HOLD = new Hold();

    static Vote merge(Vote a, Vote b) {
        if (a instanceof Raise ra) {
            return b instanceof Raise rb && rb.level() > ra.level() ? rb : ra;
        }
        return b;
    }
}

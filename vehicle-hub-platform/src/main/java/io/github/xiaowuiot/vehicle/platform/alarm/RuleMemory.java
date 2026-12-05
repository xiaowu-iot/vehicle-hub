package io.github.xiaowuiot.vehicle.platform.alarm;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 每辆车每条规则的判断状态（小状态机的记忆）。只在持有车辆状态锁时读写，所以是普通可变对象。
 */
sealed interface RuleMemory {

    /** 某个条件从什么时候开始成立：超速、停车、偏离路线。 */
    final class Since implements RuleMemory {
        Instant at;
    }

    /** 疲劳驾驶：本轮连续驾驶的开始时间、当前这次休息的开始时间。 */
    final class Fatigue implements RuleMemory {
        Instant drivingSince;
        Instant restSince;
    }

    /** 进出围栏：上一个点在哪些围栏里；第一个点只建立基准。 */
    final class Presence implements RuleMemory {
        boolean initialized;
        Set<Long> inside = new HashSet<>();
    }

    /** 区域内超速、停留：每个围栏各自的计时。 */
    final class FenceTimers implements RuleMemory {
        final Map<Long, Instant> since = new HashMap<>();
    }
}

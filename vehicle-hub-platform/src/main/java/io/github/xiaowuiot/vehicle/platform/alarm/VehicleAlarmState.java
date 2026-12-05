package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.model.Position;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * 一台终端的报警状态机：未结束的报警、各规则的判断记忆、最后位置。
 * <p>
 * 事件总线按终端号分区，同一终端的事件本来就是串行的；加锁是因为定时检查（离线超时、自动结束）在另一个线程。
 * 用 ReentrantLock 而不是 synchronized，不会在虚拟线程上钉住载体线程；无竞争时开销可以忽略。
 */
final class VehicleAlarmState {

    final ReentrantLock lock = new ReentrantLock();
    final Map<String, OpenAlarm> open = new HashMap<>(4);
    final Map<Long, RuleMemory> memory = new HashMap<>(4);
    DeviceRef device;
    Position lastPosition;
    Instant lastAt;

    VehicleAlarmState(DeviceRef device) {
        this.device = device;
    }

    boolean isOpen(String key) {
        return open.containsKey(key);
    }

    /** 规则的记忆；规则改了类型（记忆类型对不上）就换一个新的。 */
    <T extends RuleMemory> T memory(long ruleId, Class<T> type, Supplier<T> factory) {
        RuleMemory m = memory.get(ruleId);
        if (type.isInstance(m)) {
            return type.cast(m);
        }
        T created = factory.get();
        memory.put(ruleId, created);
        return created;
    }

    /** 某种围栏报警当前开着的围栏。 */
    Set<Long> openFences(AlarmCatalog.AlarmType type) {
        Set<Long> ids = new HashSet<>();
        for (OpenAlarm a : open.values()) {
            if (a.getType().equals(type) && a.getFenceId() != null) {
                ids.add(a.getFenceId());
            }
        }
        return ids;
    }
}

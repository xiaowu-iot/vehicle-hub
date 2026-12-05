package io.github.xiaowuiot.vehicle.integration.push;

import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.integration.support.VehicleScope;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * 订阅在内存里的编译结果：按事件类型建好的数组索引。一条事件进来只做一次数组查找，
 * 然后对这个类型下的几个订阅判断范围和过滤条件。不可变，配置变更时整体替换（读路径无锁）。
 */
public final class SubscriptionIndex {

    private static final Compiled[] NONE = new Compiled[0];

    /**
     * 编译好的订阅。
     *
     * @param filter   过滤条件（并且）编译成的谓词
     * @param template 字段模板，标准报文为 identity
     */
    public record Compiled(long id, String name, long targetId, Set<EventType> types, VehicleScope scope,
                           Predicate<Map<String, Object>> filter, UnaryOperator<Map<String, Object>> template) {
    }

    public static final SubscriptionIndex EMPTY = new SubscriptionIndex(List.of());

    private final Map<EventType, Compiled[]> byType = new EnumMap<>(EventType.class);
    private final int size;

    public SubscriptionIndex(Collection<Compiled> subscriptions) {
        Map<EventType, List<Compiled>> lists = new EnumMap<>(EventType.class);
        for (Compiled c : subscriptions) {
            for (EventType t : c.types()) {
                lists.computeIfAbsent(t, k -> new ArrayList<>()).add(c);
            }
        }
        for (EventType t : EventType.values()) {
            List<Compiled> l = lists.get(t);
            byType.put(t, l == null ? NONE : l.toArray(Compiled[]::new));
        }
        this.size = subscriptions.size();
    }

    public Compiled[] forType(EventType type) {
        return byType.get(type);
    }

    public int size() {
        return size;
    }

    /** 把多个过滤条件合成一个「并且」谓词。 */
    public static Predicate<Map<String, Object>> allOf(List<FilterCondition> conditions) {
        if (conditions == null || conditions.isEmpty()) {
            return m -> true;
        }
        List<Predicate<Map<String, Object>>> compiled = conditions.stream().map(FilterCondition::compile).toList();
        if (compiled.size() == 1) {
            return compiled.getFirst();
        }
        return m -> {
            for (Predicate<Map<String, Object>> p : compiled) {
                if (!p.test(m)) {
                    return false;
                }
            }
            return true;
        };
    }
}

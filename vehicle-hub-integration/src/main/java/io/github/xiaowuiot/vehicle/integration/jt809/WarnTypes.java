package io.github.xiaowuiot.vehicle.integration.jt809;

import io.github.xiaowuiot.protocol.jt809.body.VehicleBodies;

import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;

/**
 * 平台报警类型（{@code AlarmInfo.type()}，如 {@code TERMINAL_EMERGENCY}、{@code PLATFORM_OVERSPEED}）→ 809 报警类型。
 * <p>
 * 上级平台只关心几类报警，其余不上报。内置规则按类型名里的关键字匹配（平台模块的编码规则改了也大体适用），
 * 配置 {@code vh.integration.jt809.warn-types} 可以逐个覆盖，值为 0 表示这一类不上报。
 */
public final class WarnTypes {

    /** 809 报警类型里常用的几个，见 JT/T 809 附录（待核对原文）。 */
    public static final int OVERSPEED = VehicleBodies.WARN_OVERSPEED;
    public static final int FATIGUE = VehicleBodies.WARN_FATIGUE;
    public static final int EMERGENCY = VehicleBodies.WARN_EMERGENCY;
    public static final int ENTER_AREA = VehicleBodies.WARN_ENTER_AREA;
    public static final int EXIT_AREA = VehicleBodies.WARN_EXIT_AREA;
    public static final int DEVIATE = VehicleBodies.WARN_DEVIATE;

    private final Map<String, Integer> overrides;

    public WarnTypes(Map<String, Integer> overrides) {
        this.overrides = overrides == null ? Map.of() : Map.copyOf(overrides);
    }

    public OptionalInt map(String alarmType) {
        if (alarmType == null) {
            return OptionalInt.empty();
        }
        Integer configured = overrides.get(alarmType);
        if (configured != null) {
            return configured > 0 ? OptionalInt.of(configured) : OptionalInt.empty();
        }
        String t = alarmType.toUpperCase(Locale.ROOT);
        if (t.contains("EMERGENCY") || t.contains("SOS")) {
            return OptionalInt.of(EMERGENCY);
        }
        if (t.contains("OVERSPEED") || t.contains("OVER_SPEED")) {
            return OptionalInt.of(OVERSPEED);
        }
        if (t.contains("FATIGUE")) {
            return OptionalInt.of(FATIGUE);
        }
        if (t.contains("ROUTE_OFF") || t.contains("DEVIATE") || t.contains("DEVIATION")) {
            return OptionalInt.of(DEVIATE);
        }
        if (t.contains("FENCE_IN") || t.contains("AREA_IN") || t.contains("ENTER")) {
            return OptionalInt.of(ENTER_AREA);
        }
        if (t.contains("FENCE_OUT") || t.contains("AREA_OUT") || t.contains("EXIT") || t.contains("LEAVE")) {
            return OptionalInt.of(EXIT_AREA);
        }
        return OptionalInt.empty();
    }
}

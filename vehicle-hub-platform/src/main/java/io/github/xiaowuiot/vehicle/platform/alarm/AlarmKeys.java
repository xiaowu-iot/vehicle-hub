package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.core.model.SafetyAlarm;
import io.github.xiaowuiot.vehicle.platform.alarm.AlarmCatalog.AlarmType;

/**
 * 去重键：同一终端同一键的报警未结束时只更新、不重复产生。前缀区分来源，各来源只结束自己前缀下的键。
 */
final class AlarmKeys {

    static final String TERMINAL = "T:";
    static final String PLATFORM = "P:";
    static final String SAFETY = "S:";
    static final String ENERGY = "E:";
    static final String ENERGY_MIL = "E:MIL";
    static final String OFFLINE = platform(AlarmCatalog.PLATFORM_OFFLINE_TIMEOUT);

    private AlarmKeys() {
    }

    static String terminal(int bit) {
        return TERMINAL + bit;
    }

    static String platform(AlarmType type) {
        return PLATFORM + type.code().substring("PLATFORM_".length());
    }

    static String fence(AlarmType type, long fenceId) {
        return platform(type) + ":" + fenceId;
    }

    static String safety(SafetyAlarm.Category category, int typeCode) {
        return category == SafetyAlarm.Category.TPMS ? SAFETY + "TPMS" : SAFETY + category.name() + ":" + typeCode;
    }

    static String energy(int bit) {
        return ENERGY + bit;
    }

    static boolean isTerminal(String key) {
        return key.startsWith(TERMINAL);
    }

    static boolean isPlatform(String key) {
        return key.startsWith(PLATFORM);
    }

    static boolean isSafety(String key) {
        return key.startsWith(SAFETY);
    }

    static boolean isEnergyBit(String key) {
        return key.startsWith(ENERGY) && !key.equals(ENERGY_MIL);
    }

    static int bitOf(String key) {
        return Integer.parseInt(key.substring(2));
    }
}

package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.model.AlarmInfo;
import io.github.xiaowuiot.vehicle.core.model.SafetyAlarm;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 报警类型目录：类型编码统一为「来源_名称」，对外（推送、开放接口、809）用编码，界面显示名称。
 * <ul>
 *   <li>{@code TERMINAL_*}：808 位置信息里的 32 个报警标志位（按 JT/T 808-2019 表 24）</li>
 *   <li>{@code PLATFORM_*}：平台规则判断</li>
 *   <li>{@code ADAS_* / DSM_* / TPMS_* / BSD_*}：主动安全（按 JT/T 1078 配套的主动安全标准）</li>
 *   <li>{@code ENERGY_*}：GB/T 32960 通用报警标志、HJ 1239 故障灯</li>
 * </ul>
 * 级别取 core 约定：1 提示 2 一般 3 严重 4 紧急。
 */
public final class AlarmCatalog {

    public static final int HINT = 1;
    public static final int NORMAL = 2;
    public static final int SERIOUS = 3;
    public static final int URGENT = 4;

    /** 一种报警类型：编码、名称、来源、默认级别（规则上可以覆盖级别）。 */
    public record AlarmType(String code, String fixedName, AlarmInfo.Source source, int level) {

        /** 显示名称：按当前语言取资源文件；库里自定义的类型用保存的名称。 */
        public String name() {
            if (fixedName != null) {
                return fixedName;
            }
            String named = Messages.getOrDefault("platform.alarm.type." + code, null);
            if (named != null) {
                return named;
            }
            Matcher m = DYNAMIC.matcher(code);
            if (m.matches()) {
                return switch (m.group(1)) {
                    case "TERMINAL_BIT" -> Messages.get("platform.alarm.terminalBit", m.group(2));
                    case "ENERGY_BIT" -> Messages.get("platform.alarm.energyBit", m.group(2));
                    default -> Messages.get("platform.alarm.safetyUnknown", m.group(1), m.group(2));
                };
            }
            return code;
        }
    }

    private static final Pattern DYNAMIC = Pattern.compile("(TERMINAL_BIT|ENERGY_BIT|[A-Z]+)_(?:0x)?(\\w+)");


    private static final AlarmType[] TERMINAL_BITS = new AlarmType[32];
    private static final Map<String, AlarmType> ALL = new LinkedHashMap<>();
    private static final Map<Integer, AlarmType> ADAS = new LinkedHashMap<>();
    private static final Map<Integer, AlarmType> DSM = new LinkedHashMap<>();
    private static final Map<Integer, AlarmType> BSD = new LinkedHashMap<>();
    private static final AlarmType[] ENERGY_BITS = new AlarmType[32];

    /**
     * 808 里「收到应答后清零」的报警位（紧急、危险驾驶、进出区域、进出路线、路段行驶时间、非法点火、非法位移、非法开门）：
     * 终端会一直置位直到平台下发 0x8203 人工确认。
     */
    public static final long CONFIRM_REQUIRED_BITS = bits(0, 3, 20, 21, 22, 27, 28, 31);

    static {
        terminal(0, "EMERGENCY", URGENT);
        terminal(1, "OVERSPEED", SERIOUS);
        terminal(2, "FATIGUE", SERIOUS);
        terminal(3, "DANGEROUS_DRIVING", SERIOUS);
        terminal(4, "GNSS_FAULT", NORMAL);
        terminal(5, "GNSS_ANTENNA_OPEN", NORMAL);
        terminal(6, "GNSS_ANTENNA_SHORT", NORMAL);
        terminal(7, "POWER_UNDERVOLTAGE", NORMAL);
        terminal(8, "POWER_DOWN", SERIOUS);
        terminal(9, "DISPLAY_FAULT", NORMAL);
        terminal(10, "TTS_FAULT", NORMAL);
        terminal(11, "CAMERA_FAULT", NORMAL);
        terminal(12, "IC_CARD_FAULT", NORMAL);
        terminal(13, "OVERSPEED_WARNING", HINT);
        terminal(14, "FATIGUE_WARNING", HINT);
        terminal(15, "ILLEGAL_DRIVING", SERIOUS);
        terminal(16, "TIRE_PRESSURE_WARNING", HINT);
        terminal(17, "RIGHT_BLIND_SPOT", NORMAL);
        terminal(18, "DAILY_DRIVING_OVERTIME", SERIOUS);
        terminal(19, "PARKING_OVERTIME", NORMAL);
        terminal(20, "AREA_IN_OUT", SERIOUS);
        terminal(21, "ROUTE_IN_OUT", SERIOUS);
        terminal(22, "SEGMENT_TIME", NORMAL);
        terminal(23, "ROUTE_DEVIATION", SERIOUS);
        terminal(24, "VSS_FAULT", NORMAL);
        terminal(25, "FUEL_ABNORMAL", SERIOUS);
        terminal(26, "STOLEN", URGENT);
        terminal(27, "ILLEGAL_IGNITION", URGENT);
        terminal(28, "ILLEGAL_MOVE", URGENT);
        terminal(29, "COLLISION", URGENT);
        terminal(30, "ROLLOVER", URGENT);
        terminal(31, "ILLEGAL_DOOR_OPEN", URGENT);
    }

    public static final AlarmType PLATFORM_OVERSPEED = platform("OVERSPEED", SERIOUS);
    public static final AlarmType PLATFORM_FATIGUE = platform("FATIGUE", SERIOUS);
    public static final AlarmType PLATFORM_OFFLINE_TIMEOUT = platform("OFFLINE_TIMEOUT", NORMAL);
    public static final AlarmType PLATFORM_PARKING_TIMEOUT = platform("PARKING_TIMEOUT", NORMAL);
    public static final AlarmType PLATFORM_FENCE_ENTER = platform("FENCE_ENTER", SERIOUS);
    public static final AlarmType PLATFORM_FENCE_EXIT = platform("FENCE_EXIT", SERIOUS);
    public static final AlarmType PLATFORM_FENCE_OVERSPEED = platform("FENCE_OVERSPEED", SERIOUS);
    public static final AlarmType PLATFORM_FENCE_STAY = platform("FENCE_STAY", NORMAL);
    public static final AlarmType PLATFORM_ROUTE_DEVIATION = platform("ROUTE_DEVIATION", SERIOUS);

    static {
        safety(ADAS, "ADAS", 0x01, "FCW");
        safety(ADAS, "ADAS", 0x02, "LDW");
        safety(ADAS, "ADAS", 0x03, "HMW");
        safety(ADAS, "ADAS", 0x04, "PCW");
        safety(ADAS, "ADAS", 0x05, "FLC");
        safety(ADAS, "ADAS", 0x06, "TSR");
        safety(ADAS, "ADAS", 0x07, "OBSTACLE");
        safety(ADAS, "ADAS", 0x10, "ROAD_SIGN");
        safety(ADAS, "ADAS", 0x11, "SNAPSHOT");
        safety(DSM, "DSM", 0x01, "FATIGUE");
        safety(DSM, "DSM", 0x02, "PHONE");
        safety(DSM, "DSM", 0x03, "SMOKING");
        safety(DSM, "DSM", 0x04, "DISTRACTION");
        safety(DSM, "DSM", 0x05, "DRIVER_ABNORMAL");
        safety(DSM, "DSM", 0x10, "SNAPSHOT");
        safety(DSM, "DSM", 0x11, "DRIVER_CHANGE");
        safety(BSD, "BSD", 0x01, "REAR");
        safety(BSD, "BSD", 0x02, "LEFT_REAR");
        safety(BSD, "BSD", 0x03, "RIGHT_REAR");
    }

    /** 胎压报警的类型是每个轮胎的报警位组合，统一成一个类型，细节在说明里 */
    public static final AlarmType TPMS_ALARM = register(new AlarmType("TPMS_ALARM", null,
            AlarmInfo.Source.ACTIVE_SAFETY, NORMAL));

    static {
        // GB/T 32960.3 表 18 通用报警标志位
        energy(0, "TEMP_DIFF");
        energy(1, "BATTERY_HIGH_TEMP");
        energy(2, "PACK_OVERVOLTAGE");
        energy(3, "PACK_UNDERVOLTAGE");
        energy(4, "SOC_LOW");
        energy(5, "CELL_OVERVOLTAGE");
        energy(6, "CELL_UNDERVOLTAGE");
        energy(7, "SOC_HIGH");
        energy(8, "SOC_JUMP");
        energy(9, "PACK_MISMATCH");
        energy(10, "CELL_CONSISTENCY");
        energy(11, "INSULATION");
        energy(12, "DCDC_TEMP");
        energy(13, "BRAKE");
        energy(14, "DCDC_STATUS");
        energy(15, "MOTOR_CONTROLLER_TEMP");
        energy(16, "HV_INTERLOCK");
        energy(17, "MOTOR_TEMP");
        energy(18, "PACK_OVERCHARGE");
    }

    public static final AlarmType ENERGY_MIL = register(new AlarmType("ENERGY_MIL", null,
            AlarmInfo.Source.ENERGY, NORMAL));

    private AlarmCatalog() {
    }

    /** 808 报警位；保留位也给一个编码，免得终端乱置位时丢报警。 */
    public static AlarmType terminalBit(int bit) {
        AlarmType t = TERMINAL_BITS[bit];
        return t != null ? t : new AlarmType("TERMINAL_BIT_" + bit, null, AlarmInfo.Source.TERMINAL,
                NORMAL);
    }

    /** 主动安全报警类型；标准之外的（地方标准扩展）按「类别_0x编号」生成。 */
    public static AlarmType safety(SafetyAlarm.Category category, int typeCode) {
        AlarmType known = switch (category) {
            case ADAS -> ADAS.get(typeCode);
            case DSM -> DSM.get(typeCode);
            case BSD -> BSD.get(typeCode);
            case TPMS -> TPMS_ALARM;
        };
        return known != null ? known : new AlarmType("%s_0x%02X".formatted(category.name(), typeCode),
                null, AlarmInfo.Source.ACTIVE_SAFETY, NORMAL);
    }

    /** 主动安全报警级别：一级 → 一般，二级 → 严重。 */
    public static int safetyLevel(int level) {
        return switch (level) {
            case 1 -> NORMAL;
            case 2 -> SERIOUS;
            default -> HINT;
        };
    }

    public static AlarmType energyBit(int bit) {
        AlarmType t = bit >= 0 && bit < 32 ? ENERGY_BITS[bit] : null;
        return t != null ? t : new AlarmType("ENERGY_BIT_" + bit, null, AlarmInfo.Source.ENERGY,
                NORMAL);
    }

    /** 32960 最高报警等级：1 级不影响行驶 → 一般，2 级 → 严重，3 级要立即停车 → 紧急。 */
    public static int energyLevel(int gbLevel) {
        return switch (gbLevel) {
            case 3 -> URGENT;
            case 2 -> SERIOUS;
            default -> NORMAL;
        };
    }

    public static Optional<AlarmType> find(String code) {
        return Optional.ofNullable(code == null ? null : ALL.get(code.trim().toUpperCase(Locale.ROOT)));
    }

    /** 全部已知类型（前端筛选下拉框、通知策略配置）。 */
    public static List<AlarmType> all() {
        return Collections.unmodifiableList(new ArrayList<>(ALL.values()));
    }

    public static String levelName(int level) {
        return switch (level) {
            case URGENT -> Messages.get("platform.alarm.level.urgent");
            case SERIOUS -> Messages.get("platform.alarm.level.serious");
            case NORMAL -> Messages.get("platform.alarm.level.normal");
            default -> Messages.get("platform.alarm.level.hint");
        };
    }

    private static void terminal(int bit, String code, int level) {
        TERMINAL_BITS[bit] = register(new AlarmType("TERMINAL_" + code, null, AlarmInfo.Source.TERMINAL, level));
    }

    private static AlarmType platform(String code, int level) {
        return register(new AlarmType("PLATFORM_" + code, null, AlarmInfo.Source.PLATFORM, level));
    }

    private static void safety(Map<Integer, AlarmType> table, String prefix, int typeCode, String code) {
        // 0x10 以后是事件（抓拍、识别），不算违规，级别给提示
        int level = typeCode >= 0x10 ? HINT : NORMAL;
        table.put(typeCode, register(new AlarmType(prefix + "_" + code, null, AlarmInfo.Source.ACTIVE_SAFETY, level)));
    }

    private static void energy(int bit, String code) {
        ENERGY_BITS[bit] = register(new AlarmType("ENERGY_" + code, null, AlarmInfo.Source.ENERGY, NORMAL));
    }

    private static AlarmType register(AlarmType type) {
        ALL.put(type.code(), type);
        return type;
    }

    private static long bits(int... bits) {
        long v = 0;
        for (int b : bits) {
            v |= 1L << b;
        }
        return v;
    }
}

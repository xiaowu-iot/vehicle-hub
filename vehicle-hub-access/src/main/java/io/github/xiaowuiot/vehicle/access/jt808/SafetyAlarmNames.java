package io.github.xiaowuiot.vehicle.access.jt808;

import io.github.xiaowuiot.protocol.adas.AdasAlarm;
import io.github.xiaowuiot.protocol.adas.BsdAlarm;
import io.github.xiaowuiot.protocol.adas.DsmAlarm;
import io.github.xiaowuiot.protocol.adas.SafetyAlarm;
import io.github.xiaowuiot.protocol.adas.TpmsAlarm;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;

import java.util.Locale;

/**
 * 主动安全报警的类型名称。协议库里的名称是中文，这里按资源文件换成平台默认语言（终端接入线程不在请求里）。
 * 报警记录里保存的名称由平台按类型编码查目录，随界面语言显示；这里的名称用于事件推送和报警详情。
 * 资源文件里没有的类型（库升级新增）退回协议库的名称。
 */
final class SafetyAlarmNames {

    /** 胎压类型位 bit0~bit7 的名称，与协议库的 {@code TpmsAlarm.Tire.getTypeNames()} 一致。 */
    private static final int TPMS_BITS = 8;

    private SafetyAlarmNames() {
    }

    static String typeName(SafetyAlarm a) {
        Locale locale = Messages.defaultLocale();
        return switch (a) {
            case AdasAlarm x -> byType("adas", x.getType(), locale, a);
            case DsmAlarm x -> byType("dsm", x.getType(), locale, a);
            case BsdAlarm x -> byType("bsd", x.getType(), locale, a);
            case TpmsAlarm x -> {
                for (TpmsAlarm.Tire t : x.getTires()) {
                    if ((t.types & 0xFE) != 0) {
                        yield Messages.get(locale, "access.alarm.tpms.alarm", tireTypes(t.types, locale));
                    }
                }
                yield Messages.get(locale, "access.alarm.tpms.0");
            }
            default -> a.typeName();
        };
    }

    /** 一个轮胎的类型位名称，多个用顿号 / 逗号连接。 */
    static String tireTypes(int types, Locale locale) {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i < TPMS_BITS; i++) {
            if ((types >> i & 1) == 1) {
                sb.append(sb.isEmpty() ? "" : Messages.get(locale, "access.alarm.separator"))
                        .append(Messages.get(locale, "access.alarm.tpms." + i));
            }
        }
        return sb.isEmpty() ? Messages.get(locale, "access.alarm.tpms.0") : sb.toString();
    }

    private static String byType(String category, int type, Locale locale, SafetyAlarm a) {
        String key = "access.alarm." + category + "." + type;
        String name = Messages.source().getMessage(key, null, null, locale);
        return name != null ? name : a.typeName();
    }
}

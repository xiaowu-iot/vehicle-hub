package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.model.Position;

import java.util.Map;

/**
 * 终端报警位的说明：带了附加信息的（超速 0x11、进出区域 0x12、路段行驶时间 0x13）把细节写进去。
 */
final class TerminalAlarmDetail {

    private TerminalAlarmDetail() {
    }

    static String of(int bit, Position p) {
        return switch (bit) {
            case 1, 13 -> {
                String base = Messages.get("platform.alarm.detail.speed", "%.1f".formatted(p.speed()));
                yield extra(p, "0x11") instanceof Map<?, ?> m && m.get("areaId") instanceof Number id
                        && id.longValue() != 0 ? base + Messages.get("platform.alarm.detail.areaSuffix", String.valueOf(id)) : base;
            }
            case 20, 21 -> extra(p, "0x12") instanceof Map<?, ?> m
                    ? Messages.get("platform.alarm.detail.area", String.valueOf(m.get("areaId")),
                    Messages.get(Integer.valueOf(0).equals(m.get("direction")) ? "platform.alarm.detail.in" : "platform.alarm.detail.out"))
                    : null;
            case 22 -> extra(p, "0x13") instanceof Map<?, ?> m
                    ? Messages.get("platform.alarm.detail.segment", String.valueOf(m.get("segmentId")), String.valueOf(m.get("seconds")),
                    Messages.get(Integer.valueOf(0).equals(m.get("result")) ? "platform.alarm.detail.tooShort" : "platform.alarm.detail.tooLong"))
                    : null;
            default -> null;
        };
    }

    private static Object extra(Position p, String id) {
        return p.extras().get(id);
    }
}

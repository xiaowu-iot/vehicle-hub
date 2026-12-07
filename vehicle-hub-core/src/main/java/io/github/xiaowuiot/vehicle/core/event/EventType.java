package io.github.xiaowuiot.vehicle.core.event;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 事件类型：总线订阅、推送订阅、WebSocket 订阅都按它过滤。{@link #code()} 用于对外（推送报文、配置），不要改。
 */
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum EventType {

    DEVICE_ONLINE("device.online", "core.event.deviceOnline"),
    DEVICE_OFFLINE("device.offline", "core.event.deviceOffline"),
    LOCATION("location", "core.event.location"),
    SAFETY_ALARM("safety.alarm", "core.event.safetyAlarm"),
    ATTACHMENT("safety.attachment", "core.event.attachment"),
    MEDIA("media", "core.event.media"),
    PASS_THROUGH("pass-through", "core.event.passThrough"),
    DRIVER("driver", "core.event.driver"),
    RECORDER("recorder", "core.event.recorder"),
    ENERGY("energy", "core.event.energy"),
    COMMAND_REPLY("command.reply", "core.event.commandReply"),
    GB28181("gb28181", "core.event.gb28181"),
    RAW_FRAME("raw", "core.event.rawFrame"),
    ALARM_RAISED("alarm.raised", "core.event.alarmRaised"),
    ALARM_CLOSED("alarm.closed", "core.event.alarmClosed"),
    ALARM_HANDLED("alarm.handled", "core.event.alarmHandled");

    private final String code;
    private final String labelKey;

    /** 当前语言的显示名。 */
    public String label() {
        return Messages.get(labelKey);
    }

    public static EventType ofCode(String code) {
        for (EventType t : values()) {
            if (t.code.equals(code)) {
                return t;
            }
        }
        throw new IllegalArgumentException(Messages.get("core.event.unknownType", code));
    }
}

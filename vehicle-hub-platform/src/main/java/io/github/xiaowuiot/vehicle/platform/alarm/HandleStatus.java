package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;

/**
 * 报警处置状态。取值和 core {@code AlarmHandled.result} 一致（UNHANDLED 除外）。
 */
public enum HandleStatus {
    UNHANDLED("platform.handleStatus.UNHANDLED"),
    CONFIRMED("platform.handleStatus.CONFIRMED"),
    FALSE_ALARM("platform.handleStatus.FALSE_ALARM"),
    IGNORED("platform.handleStatus.IGNORED"),
    RESOLVED("platform.handleStatus.RESOLVED");

    private final String label;

    HandleStatus(String label) {
        this.label = label;
    }

    public String label() {
        return Messages.get(label);
    }
}

package io.github.xiaowuiot.vehicle.access.jt808;

import io.github.xiaowuiot.protocol.adas.AdasAlarm;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SafetyAlarmNamesTest {

    @AfterEach
    void reset() {
        Messages.setDefaultLocale(Messages.CHINESE);
    }

    @Test
    void namesFollowPlatformDefaultLocale() {
        AdasAlarm a = new AdasAlarm();
        a.base(1, 0, AdasAlarm.FORWARD_COLLISION, 1, 0, 0, 0, null, null);
        assertThat(SafetyAlarmNames.typeName(a)).isEqualTo(a.typeName()).isEqualTo("前向碰撞报警");
        Messages.setDefaultLocale(Messages.ENGLISH);
        assertThat(SafetyAlarmNames.typeName(a)).isEqualTo("Forward collision warning");
        assertThat(SafetyAlarmNames.tireTypes(0b110, Messages.ENGLISH)).isEqualTo("Pressure too high, Pressure too low");
    }
}

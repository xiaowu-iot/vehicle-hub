package io.github.xiaowuiot.vehicle.core.command;

import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CommandI18nTest {

    @AfterEach
    void reset() {
        LocaleContextHolder.resetLocaleContext();
        Messages.setDefaultLocale(Messages.CHINESE);
    }

    @Test
    void commandNamesFollowLocale() {
        assertThat(new DeviceCommand.QueryLocation().displayName()).isEqualTo("位置查询");
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        assertThat(new DeviceCommand.QueryLocation().displayName()).isEqualTo("Query location");
        assertThat(new DeviceCommand.ControlVehicle(true).displayName()).isEqualTo("Lock doors");
    }

    @Test
    void eventLabelsAndValidationMessagesFollowLocale() {
        assertThat(EventType.LOCATION.label()).isEqualTo("位置");
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        assertThat(EventType.LOCATION.label()).isEqualTo("Location");
        assertThatThrownBy(() -> new ParameterValue.Bytes("0"))
                .hasMessage("Not valid hex: 0");
    }
}

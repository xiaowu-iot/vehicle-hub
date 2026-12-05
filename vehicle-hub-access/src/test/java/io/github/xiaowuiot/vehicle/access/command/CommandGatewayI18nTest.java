package io.github.xiaowuiot.vehicle.access.command;

import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;

import java.util.Locale;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

class CommandGatewayI18nTest {

    @AfterEach
    void reset() {
        LocaleContextHolder.resetLocaleContext();
        Messages.setDefaultLocale(Messages.CHINESE);
    }

    @Test
    void timeoutMessageFollowsLocale() {
        var command = new DeviceCommand.QueryLocation();
        BizException zh = Jt808CommandGateway.translateError("13800000000", command, new TimeoutException());
        assertThat(zh.getMessage()).isEqualTo("终端 13800000000 应答超时：位置查询");

        LocaleContextHolder.setLocale(Locale.ENGLISH);
        BizException en = Jt808CommandGateway.translateError("13800000000", command, new TimeoutException());
        assertThat(en.getMessage()).isEqualTo("Terminal 13800000000 did not respond in time: Query location");
    }

    @Test
    void offlineGatewayMessageInEnglish() {
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        var failed = new OfflineCommandGateway().send("1", new DeviceCommand.QueryLocation(), null);
        assertThat(failed).failsWithin(java.time.Duration.ofSeconds(1)).withThrowableOfType(java.util.concurrent.ExecutionException.class)
                .withCauseInstanceOf(BizException.class)
                .withMessageContaining("Terminal 1 is offline (JT/T 808 access is not enabled)");
    }
}

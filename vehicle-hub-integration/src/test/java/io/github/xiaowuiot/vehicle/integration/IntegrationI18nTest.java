package io.github.xiaowuiot.vehicle.integration;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.integration.push.FilterCondition;
import io.github.xiaowuiot.vehicle.integration.push.FilterCondition.Operator;
import io.github.xiaowuiot.vehicle.integration.support.OutboundGuard;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 平台互联模块的错误和标签跟随请求语言：英文有对应文案，默认（无请求语言）是中文。 */
class IntegrationI18nTest {

    @AfterEach
    void reset() {
        LocaleContextHolder.resetLocaleContext();
    }

    @Test
    void errorCodeMessagesFollowTheRequestLanguage() {
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        assertThat(new BizException(IntegrationError.NAME_EXISTS).getMessage()).isEqualTo("Name already exists");
        assertThat(new BizException(IntegrationError.JT809_LINK_OFFLINE).getMessage()).startsWith("The 809 main link");
        LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);
        assertThat(new BizException(IntegrationError.NAME_EXISTS).getMessage()).isEqualTo("名称已存在");
    }

    @Test
    void validationMessagesWithArgumentsAreLocalized() {
        FilterCondition bad = new FilterCondition("data.speed", Operator.GT, "abc");
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        assertThatThrownBy(bad::compile).isInstanceOf(BizException.class)
                .hasMessage("The GT value for field data.speed must be a number");
        LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);
        assertThatThrownBy(bad::compile).isInstanceOf(BizException.class)
                .hasMessage("字段 data.speed 的 GT 比较值必须是数字");
    }

    @Test
    void outboundGuardDescribesWhyInEnglish() {
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        assertThat(Messages.get("outbound.deny.private")).startsWith("is a private network address");
        assertThat(BizException.i18n(IntegrationError.OUTBOUND_DENIED, "outbound.empty").getMessage())
                .isEqualTo("The target address is empty");
        assertThat(OutboundGuard.describe(new java.net.UnknownHostException("x.invalid"))).isEqualTo("Cannot resolve x.invalid");
    }

    @Test
    void eventTypeLabelsAreLocalizedAndCodesStay() {
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        assertThat(Messages.getOrDefault("integration.eventType.DEVICE_ONLINE", "上线")).isEqualTo("Online");
        LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);
        assertThat(Messages.getOrDefault("integration.eventType.DEVICE_ONLINE", "x")).isEqualTo("上线");
    }

    @Test
    void backgroundThreadsUseTheDefaultLanguage() {
        Messages.setDefaultLocale(Locale.ENGLISH);
        try {
            assertThat(Messages.get("forward.closeReason.manual")).isEqualTo("Manual reconnect");
        } finally {
            Messages.setDefaultLocale(Messages.CHINESE);
        }
        assertThat(Messages.get("forward.closeReason.manual")).isEqualTo("手动重连");
    }
}

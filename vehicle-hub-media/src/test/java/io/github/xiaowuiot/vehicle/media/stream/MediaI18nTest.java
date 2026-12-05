package io.github.xiaowuiot.vehicle.media.stream;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.media.MediaError;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MediaI18nTest {

    @AfterEach
    void reset() {
        LocaleContextHolder.resetLocaleContext();
    }

    @Test
    void streamIdErrorsFollowLocale() {
        assertThatThrownBy(() -> StreamId.parse("bad")).hasMessage("流标识格式不正确：bad");
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        assertThatThrownBy(() -> StreamId.parse("bad")).isInstanceOf(BizException.class)
                .hasMessage("Invalid stream ID: bad");
        assertThatThrownBy(() -> StreamId.live("a-b", 1)).hasMessageContaining("letters and digits");
    }

    @Test
    void labelsAndErrorCodesFollowLocale() {
        assertThat(CloseReason.IDLE.label()).isEqualTo("没人观看");
        assertThat(new StreamSpec.Talk("1", 36).purpose()).isEqualTo("双向对讲");
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        assertThat(CloseReason.IDLE.label()).isEqualTo("No viewers");
        assertThat(new StreamSpec.Talk("1", 36).purpose()).isEqualTo("Two-way talk");
        assertThat(new BizException(MediaError.TOKEN_INVALID).getMessage()).isEqualTo("Play token is invalid or expired");
    }
}

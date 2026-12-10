package io.github.xiaowuiot.vehicle.media.stream;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.media.support.FakeCommandGateway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;

import java.time.Duration;
import java.time.ZoneId;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StreamSignalingTest {

    private final FakeCommandGateway gateway = new FakeCommandGateway();
    private final StreamSignaling signaling;

    StreamSignalingTest() {
        var endpoint = new MediaEndpoint("192.168.4.161", 0);
        endpoint.bound(7810, 7811);
        signaling = new StreamSignaling(() -> gateway, endpoint, ZoneId.of("Asia/Shanghai"), Duration.ofSeconds(15),
                Runnable::run);
    }

    @AfterEach
    void reset() {
        LocaleContextHolder.resetLocaleContext();
    }

    private static StreamSpec.Live live() {
        return new StreamSpec.Live("13800000001", 1, StreamType.SUB, true);
    }

    @Test
    void targetIsTheAddressSentToTheTerminal() {
        assertThat(signaling.target(live())).isEqualTo("192.168.4.161:7810");
    }

    @Test
    void startTimeoutNamesTheStreamAddress() {
        gateway.respond(c -> CompletableFuture.failedFuture(
                new BizException(CommonError.COMMAND_TIMEOUT, "终端 13800000001 应答超时：实时音视频")));
        assertThatThrownBy(() -> signaling.start(live()).get())
                .isInstanceOf(ExecutionException.class)
                .cause().isInstanceOf(BizException.class)
                .hasMessage("终端 13800000001 应答超时：实时音视频（下发给终端的推流地址是 192.168.4.161:7810，"
                        + "确认终端能访问到；地址不对就改 vh.public-host）");

        LocaleContextHolder.setLocale(Locale.ENGLISH);
        gateway.respond(c -> CompletableFuture.failedFuture(
                new BizException(CommonError.COMMAND_TIMEOUT, "Terminal 13800000001 did not reply")));
        assertThatThrownBy(() -> signaling.start(live()).get())
                .cause().hasMessageContaining("stream address sent to the terminal: 192.168.4.161:7810");
    }

    @Test
    void otherFailuresAreUnchanged() {
        var offline = new BizException(CommonError.DEVICE_OFFLINE, "offline");
        gateway.respond(c -> CompletableFuture.failedFuture(offline));
        assertThatThrownBy(() -> signaling.start(live()).get()).cause().isSameAs(offline);
    }
}

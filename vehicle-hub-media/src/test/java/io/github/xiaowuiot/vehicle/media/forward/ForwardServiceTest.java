package io.github.xiaowuiot.vehicle.media.forward;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.common.ErrorCode;
import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.core.security.IpWhitelist;
import io.github.xiaowuiot.vehicle.media.MediaError;
import io.github.xiaowuiot.vehicle.media.MediaProperties;
import io.github.xiaowuiot.vehicle.media.play.PlayTokenService;
import io.github.xiaowuiot.vehicle.media.stream.StreamId;
import io.github.xiaowuiot.vehicle.media.stream.StreamType;
import io.github.xiaowuiot.vehicle.media.support.MutableClock;
import org.assertj.core.api.ThrowingConsumer;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ForwardServiceTest {

    private static final String HOOK_SECRET = "hook-secret-0123456789";

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-04T08:00:00Z"));
    private final PlayTokenService tokens = new PlayTokenService(new byte[32], clock, Duration.ofMinutes(10));
    private final AtomicReference<ForwardSettings> settings = new AtomicReference<>(settings(true, Set.of(
            ForwardFormat.FLV, ForwardFormat.HLS, ForwardFormat.RTSP), "http://10.0.0.1:8086"));
    private final Set<String> forbidden = new HashSet<>();
    private final ForwardService service = new ForwardService(settings::get, true, tokens, null, null, null,
            DeviceDirectory.NONE, guard(t -> !forbidden.contains(t)), new MediaProperties.Talk(), () -> null);

    private static ForwardSettings settings(boolean enabled, Set<ForwardFormat> formats, String hookBase) {
        return new ForwardSettings(enabled, "http://10.0.0.5:8099", "api", HOOK_SECRET, "", IpWhitelist.ANY,
                hookBase, "live", "rtmp://127.0.0.1:1935/{app}/{stream}", formats, "https://media.example.com",
                "rtsp://media.example.com:554", "", StreamType.SUB, false, Duration.ofSeconds(30),
                Duration.ofMinutes(120));
    }

    @Test
    void issuesUrlsWithAForwardTokenBoundToTheStream() {
        var play = service.issue("13800138000", 1);

        assertThat(play.stream()).isEqualTo("live/13800138000_1");
        assertThat(play.urls()).containsOnlyKeys("flv", "hls", "rtsp");
        assertThat(play.expiresAt()).isEqualTo(clock.instant().plus(Duration.ofMinutes(120)));
        String token = ForwardUrls.query(URI.create(play.urls().get("flv")).getRawQuery()).get("token");
        StreamId id = StreamId.live("13800138000", 1);
        assertThat(tokens.verify(id, PlayTokenService.Scope.FORWARD, token)).isTrue();
        assertThat(tokens.verify(id, PlayTokenService.Scope.PLAY, token)).as("不能拿去平台自己的播放地址").isFalse();
    }

    @Test
    void refusesWhenDisabledUnconfiguredReservedOrOutOfScope() {
        assertThatThrownBy(() -> service.issue("13800138000", 36)).as("对讲通道")
                .satisfies(error(MediaError.CHANNEL_RESERVED));
        assertThatThrownBy(() -> service.issue("13800138000", 0))
                .satisfies(error(CommonError.BAD_REQUEST));
        assertThatThrownBy(() -> service.issue(" ", 1)).isInstanceOf(BizException.class);

        forbidden.add("13900000000");
        assertThatThrownBy(() -> service.issue("13900000000", 1))
                .satisfies(error(CommonError.FORBIDDEN));

        settings.set(settings(true, Set.of(ForwardFormat.RTMP), ""));
        assertThatThrownBy(() -> service.issue("13800138000", 1)).as("RTMP 没配置对外地址")
                .satisfies(error(MediaError.FORWARD_NOT_CONFIGURED));

        settings.set(settings(false, EnumSet.allOf(ForwardFormat.class), ""));
        assertThatThrownBy(() -> service.issue("13800138000", 1))
                .satisfies(error(MediaError.FORWARD_DISABLED));
    }

    @Test
    void settingsViewNeverReturnsSecrets() {
        var view = service.settingsView();

        assertThat(view.apiSecretSet()).isTrue();
        assertThat(view.hookSecretSet()).isTrue();
        assertThat(view.toString()).doesNotContain(HOOK_SECRET);
        assertThat(view.hookUrls()).containsEntry("hook.on_play",
                "http://10.0.0.1:8086/media/forward/hook/on_play?secret=***");
        assertThat(view.formats()).containsExactly("FLV", "HLS", "RTSP");
    }

    @Test
    void checksTheHookConfigurationOfZlm() {
        ForwardSettings s = settings.get();
        Map<String, String> config = new HashMap<>();
        config.put("hook.enable", "1");
        config.put("hook.on_play", ForwardUrls.hookUrl(s, "on_play"));
        config.put("hook.on_stream_not_found", ForwardUrls.hookUrl(s, "on_stream_not_found"));
        config.put("hook.on_stream_none_reader", "http://elsewhere/hook");
        config.put("protocol.auto_close", "0");

        var checks = ForwardService.checks(s, config);

        assertThat(checks).extracting(ForwardDtos.Check::key).containsExactly("hook.enable", "hook.on_play",
                "hook.on_publish", "hook.on_stream_not_found", "hook.on_stream_none_reader",
                "hook.on_rtp_server_timeout", "protocol.auto_close");
        assertThat(checks).filteredOn(ForwardDtos.Check::ok).extracting(ForwardDtos.Check::key)
                .containsExactly("hook.enable", "hook.on_play", "hook.on_stream_not_found", "protocol.auto_close");
        // on_publish 防假推流、on_rtp_server_timeout 只有国标用，都不是必需的
        assertThat(checks).filteredOn(c -> c.key().equals("hook.on_publish")
                        || c.key().equals("hook.on_rtp_server_timeout"))
                .hasSize(2).allSatisfy(c -> assertThat(c.required()).isFalse());
        assertThat(checks).extracting(ForwardDtos.Check::value).noneMatch(v -> v.contains(HOOK_SECRET));
    }

    private static ThrowingConsumer<Throwable> error(ErrorCode code) {
        return e -> assertThat(e)
                .isInstanceOfSatisfying(BizException.class, b -> assertThat(b.getError()).isEqualTo(code));
    }

    private static AccessGuard guard(Predicate<String> terminals) {
        return new AccessGuard() {
            @Override
            public Optional<CurrentUser> currentUser() {
                return Optional.empty();
            }

            @Override
            public void checkTerminal(String terminalId) {
                if (!terminals.test(terminalId)) {
                    throw new BizException(CommonError.FORBIDDEN);
                }
            }

            @Override
            public void checkVehicle(long vehicleId) {
            }

            @Override
            public boolean hasPermission(String permission) {
                return true;
            }

            @Override
            public Predicate<Long> orgFilter() {
                return org -> true;
            }
        };
    }
}

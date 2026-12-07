package io.github.xiaowuiot.vehicle.media.gb28181;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.gb28181.GbInvite;
import io.github.xiaowuiot.vehicle.core.gb28181.GbMediaTarget;
import io.github.xiaowuiot.vehicle.core.gb28181.GbPtz;
import io.github.xiaowuiot.vehicle.core.gb28181.GbSignaling;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.core.security.IpWhitelist;
import io.github.xiaowuiot.vehicle.media.MediaError;
import io.github.xiaowuiot.vehicle.media.forward.ForwardFormat;
import io.github.xiaowuiot.vehicle.media.forward.ForwardHooks.HookEvent;
import io.github.xiaowuiot.vehicle.media.forward.ForwardSettings;
import io.github.xiaowuiot.vehicle.media.forward.ZlmClient;
import io.github.xiaowuiot.vehicle.media.play.PlayTokenService;
import io.github.xiaowuiot.vehicle.media.stream.StreamType;
import io.github.xiaowuiot.vehicle.media.support.MutableClock;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GbPlayManagerTest {

    static final String DEV = "34020000001320000001";
    static final String CH = "34020000001310000001";
    static final String STREAM = DEV + "_" + CH;
    static final String HOOK_SECRET = "0123456789abcdef0123";

    final MutableClock clock = new MutableClock(Instant.parse("2026-12-07T02:00:00Z"));
    final FakeZlm zlm = new FakeZlm();
    final FakeSignaling signaling = new FakeSignaling();
    final AtomicReference<ForwardSettings> forward = new AtomicReference<>(forward("http://10.0.0.5:8099", HOOK_SECRET));
    final GbMediaSettings gb = new GbMediaSettings(true, "203.0.113.10", GbMediaTarget.Transport.UDP, "rtp",
            "3402000000");
    final GbPlayManager manager = new GbPlayManager(signaling, zlm, forward::get, () -> gb, clock,
            Duration.ofSeconds(20));
    final PlayTokenService tokens = new PlayTokenService(new byte[32], clock, Duration.ofMinutes(10));

    @Test
    void firstViewerInvitesAndOthersShare() {
        manager.acquire(DEV, CH);
        assertThat(zlm.opened).containsExactly("rtp/" + STREAM + "/0");
        assertThat(signaling.invites).singleElement().satisfies(t -> {
            assertThat(t.ip()).isEqualTo("203.0.113.10");
            assertThat(t.port()).isEqualTo(30002);
            assertThat(t.ssrc()).isEqualTo("0200000001");
        });
        assertThat(manager.plays()).singleElement().satisfies(p -> {
            assertThat(p.state()).isEqualTo("PLAYING");
            assertThat(p.port()).isEqualTo(30002);
        });

        manager.acquire(DEV, CH);
        assertThat(signaling.invites).hasSize(1);
        assertThat(manager.expecting(STREAM)).isTrue();
    }

    @Test
    void byeAfterGraceWhenNobodyWatches() {
        manager.acquire(DEV, CH);
        assertThat(manager.noReader(STREAM)).isTrue();

        clock.advance(Duration.ofSeconds(10));
        manager.sweep();
        assertThat(signaling.byes).isEmpty();

        // 宽限期到了，ZLMediaKit 说还有人在看：顺延
        zlm.readers.put(STREAM, 1);
        clock.advance(Duration.ofSeconds(25));
        manager.sweep();
        assertThat(signaling.byes).isEmpty();

        zlm.readers.clear();
        clock.advance(Duration.ofSeconds(31));
        manager.sweep();
        assertThat(signaling.byes).containsExactly("call-1");
        assertThat(zlm.closed).containsExactly(STREAM);
        assertThat(manager.plays()).isEmpty();
    }

    @Test
    void rtpTimeoutAndDeviceEventsRelease() {
        manager.acquire(DEV, CH);
        manager.rtpTimeout(STREAM);
        assertThat(signaling.byes).containsExactly("call-1");
        assertThat(zlm.closed).containsExactly(STREAM);

        manager.acquire(DEV, CH);
        manager.deviceBye("call-2");
        // 设备自己挂断的不再发 BYE
        assertThat(signaling.byes).containsExactly("call-1");
        assertThat(zlm.closed).hasSize(2);

        manager.acquire(DEV, CH);
        manager.deviceOffline(DEV);
        assertThat(manager.plays()).isEmpty();
        assertThat(zlm.closed).hasSize(3);
    }

    @Test
    void failedInviteClosesTheRtpServer() {
        signaling.fail = true;
        manager.acquire(DEV, CH);
        assertThat(manager.plays()).isEmpty();
        assertThat(zlm.closed).containsExactly(STREAM);
        // SSRC 归还了，下次还能用同一个序号段
        signaling.fail = false;
        manager.acquire(DEV, CH);
        assertThat(signaling.invites.getLast().ssrc()).isEqualTo("0200000002");
    }

    @Test
    void offlineDeviceIsNotInvited() {
        signaling.online = false;
        manager.acquire(DEV, CH);
        assertThat(zlm.opened).isEmpty();
        assertThat(manager.plays()).isEmpty();
    }

    @Test
    void leftoverRtpServerIsClosedAndReopened() {
        zlm.failFirstOpen = true;
        manager.acquire(DEV, CH);
        assertThat(zlm.closed).containsExactly(STREAM);
        assertThat(zlm.opened).hasSize(2);
        assertThat(manager.plays()).hasSize(1);
    }

    @Test
    void hooksCheckTokenAndOnlyAcceptExpectedPublish() {
        GbHooks hooks = new GbHooks(forward::get, () -> gb, tokens, manager, Runnable::run);
        assertThat(hooks.handles("rtp")).isTrue();
        assertThat(hooks.handles("live")).isFalse();

        String token = tokens.issue("rtp/" + STREAM, PlayTokenService.Scope.GB28181, Duration.ofMinutes(5)).token();
        assertThat(hooks.onStreamNotFound(event(STREAM, "foo=1")).code()).isNotZero();
        assertThat(hooks.onPublish(event(STREAM, null)).code()).isNotZero();

        assertThat(hooks.onStreamNotFound(event(STREAM, "token=" + token)).code()).isZero();
        assertThat(signaling.invites).hasSize(1);
        assertThat(hooks.onPlay(event(STREAM, "token=" + token)).code()).isZero();
        assertThat(hooks.onPublish(event(STREAM, null)).code()).isZero();
        // 令牌绑定流名：拿 A 路的令牌看不了 B 路
        assertThat(hooks.onPlay(event(DEV + "_34020000001310000002", "token=" + token)).code()).isNotZero();
        // 1078 转发的令牌不能用来看国标流
        String forwardToken = tokens.issue("rtp/" + STREAM, PlayTokenService.Scope.FORWARD, Duration.ofMinutes(5))
                .token();
        assertThat(hooks.onPlay(event(STREAM, "token=" + forwardToken)).code()).isNotZero();

        assertThat(hooks.onNoneReader(event(STREAM, null)).close()).isFalse();
        assertThat(hooks.onNoneReader(event("other_1", null)).close()).isTrue();

        hooks.onRtpServerTimeout(new GbHooks.RtpTimeoutEvent("zlm", "rtp", "__defaultVhost__", STREAM, 30002, 0, 0L));
        assertThat(manager.plays()).isEmpty();
    }

    @Test
    void playServiceSignsUrlsAndChecksConfiguration() {
        Set<String> forbidden = new java.util.HashSet<>();
        GbPlayService service = new GbPlayService(forward::get, () -> gb, tokens, manager,
                guard(t -> !forbidden.contains(t)));
        GbPlayService.GbPlayView view = service.play(DEV, CH);
        assertThat(view.url()).startsWith("https://media.example.com/rtp/" + STREAM + ".live.flv?token=");
        String token = view.url().substring(view.url().indexOf("token=") + 6);
        assertThat(tokens.verify("rtp/" + STREAM, PlayTokenService.Scope.GB28181, token)).isTrue();
        assertThat(service.issue(DEV, "").channelId()).isEqualTo(DEV);
        assertThat(service.issue(DEV, CH).urls()).containsKeys("flv", "hls");

        assertThatThrownBy(() -> service.play("bad/id", CH)).isInstanceOf(BizException.class);
        forbidden.add(DEV);
        assertThatThrownBy(() -> service.play(DEV, CH)).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.getError()).isEqualTo(CommonError.FORBIDDEN));
        forward.set(forward("", ""));
        assertThatThrownBy(() -> service.play("34020000001320000009", CH)).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.getError()).isEqualTo(MediaError.GB28181_NOT_CONFIGURED));
    }

    private static HookEvent event(String stream, String params) {
        return new HookEvent("zlm", "rtp", stream, "__defaultVhost__", "http", params, "10.0.0.9", "1");
    }

    private static ForwardSettings forward(String apiUrl, String hookSecret) {
        return new ForwardSettings(true, apiUrl, "api", hookSecret, "", IpWhitelist.ANY, "http://10.0.0.1:8086",
                "live", "rtmp://127.0.0.1:1935/{app}/{stream}", Set.of(ForwardFormat.FLV, ForwardFormat.HLS),
                "https://media.example.com", "", "", StreamType.SUB, false, Duration.ofSeconds(30),
                Duration.ofMinutes(60));
    }

    private static AccessGuard guard(Predicate<String> allowed) {
        return new AccessGuard() {
            @Override
            public Optional<CurrentUser> currentUser() {
                return Optional.empty();
            }

            @Override
            public void checkTerminal(String terminalId) {
                if (!allowed.test(terminalId)) {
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
                return o -> true;
            }
        };
    }

    /** 记录调用的 ZLMediaKit：收流端口从 30002 起分配。 */
    static final class FakeZlm extends ZlmClient {
        final List<String> opened = new ArrayList<>();
        final List<String> closed = new ArrayList<>();
        final Map<String, Integer> readers = new HashMap<>();
        boolean failFirstOpen;

        FakeZlm() {
            super(JsonMapper.builder().build());
        }

        @Override
        public int openRtpServer(String apiUrl, String secret, String app, String streamId, int tcpMode) {
            opened.add(app + "/" + streamId + "/" + tcpMode);
            if (failFirstOpen) {
                failFirstOpen = false;
                throw new BizException(MediaError.ZLM_FAILED, "This stream already exists");
            }
            return 30002;
        }

        @Override
        public boolean closeRtpServer(String apiUrl, String secret, String app, String streamId) {
            closed.add(streamId);
            return true;
        }

        @Override
        public Map<String, Integer> readers(String apiUrl, String secret, String app) {
            return Map.copyOf(readers);
        }
    }

    static final class FakeSignaling implements GbSignaling {
        final List<GbMediaTarget> invites = new CopyOnWriteArrayList<>();
        final List<String> byes = new CopyOnWriteArrayList<>();
        volatile boolean online = true;
        volatile boolean fail;
        int calls;

        @Override
        public boolean online(String deviceId) {
            return online;
        }

        @Override
        public CompletableFuture<GbInvite> invite(String deviceId, String channelId, GbMediaTarget target) {
            invites.add(target);
            if (fail) {
                return CompletableFuture.failedFuture(new BizException(CommonError.COMMAND_REJECTED));
            }
            return CompletableFuture.completedFuture(new GbInvite(deviceId, channelId, "call-" + (++calls),
                    target.ssrc()));
        }

        @Override
        public CompletableFuture<Void> bye(String callId) {
            byes.add(callId);
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<Void> ptz(String deviceId, String channelId, GbPtz ptz) {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<Void> refreshCatalog(String deviceId) {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<Void> refreshDeviceInfo(String deviceId) {
            return CompletableFuture.completedFuture(null);
        }
    }
}

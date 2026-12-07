package io.github.xiaowuiot.vehicle.media.forward;

import io.github.xiaowuiot.protocol.jt1078.media.MediaStream;
import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.security.IpWhitelist;
import io.github.xiaowuiot.vehicle.media.MediaError;
import io.github.xiaowuiot.vehicle.media.forward.ForwardHooks.HookEvent;
import io.github.xiaowuiot.vehicle.media.gb28181.GbHooks;
import io.github.xiaowuiot.vehicle.media.play.PlayTokenService;
import io.github.xiaowuiot.vehicle.media.stream.CloseReason;
import io.github.xiaowuiot.vehicle.media.stream.IngestRoute;
import io.github.xiaowuiot.vehicle.media.stream.MediaEndpoint;
import io.github.xiaowuiot.vehicle.media.stream.Publisher;
import io.github.xiaowuiot.vehicle.media.stream.StreamId;
import io.github.xiaowuiot.vehicle.media.stream.StreamManager;
import io.github.xiaowuiot.vehicle.media.stream.StreamSignaling;
import io.github.xiaowuiot.vehicle.media.stream.StreamType;
import io.github.xiaowuiot.vehicle.media.support.FakeCommandGateway;
import io.github.xiaowuiot.vehicle.media.support.MutableClock;
import io.netty.buffer.ByteBuf;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 回调处理和转发的流生命周期：鉴权、按需开流、没人看后宽限期停流、推流签名。用真实的 {@link StreamManager}，
 * 指令网关和 ZLMediaKit 接口是假的。
 */
class ForwardHooksTest {

    private static final String TERMINAL = "13800138000";
    private static final String STREAM = TERMINAL + "_1";
    private static final StreamId ID = StreamId.live(TERMINAL, 1);
    private static final String HOOK_SECRET = "hook-secret-0123456789";
    private static final Duration GRACE = Duration.ofSeconds(30);

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-04T08:00:00Z"));
    private final FakeCommandGateway gateway = new FakeCommandGateway();
    private final PlayTokenService tokens = new PlayTokenService(new byte[32], clock, Duration.ofMinutes(10));
    private final AtomicReference<ForwardSettings> settings = new AtomicReference<>();
    private final FakeZlm zlm = new FakeZlm();
    private StreamManager streams;
    private ForwardRelay relay;
    private ForwardManager manager;
    private ForwardHooks hooks;

    @BeforeEach
    void setUp() {
        settings.set(settings(true, HOOK_SECRET, IpWhitelist.ANY));
        var endpoint = new MediaEndpoint("10.0.0.1", 0);
        endpoint.bound(7810, 0);
        var signaling = new StreamSignaling(() -> gateway, endpoint, ZoneId.of("Asia/Shanghai"), Duration.ofSeconds(10),
                Runnable::run);
        relay = new ForwardRelay(settings::get);
        streams = new StreamManager(signaling, clock, new StreamManager.Limits(GRACE, Duration.ofSeconds(20), 10, 10),
                List.of(relay));
        manager = new ForwardManager(streams, relay, zlm, settings::get, clock, Duration.ofSeconds(30));
        hooks = new ForwardHooks(settings::get, tokens, manager, Runnable::run);
    }

    @AfterEach
    void tearDown() {
        relay.close();
    }

    private static ForwardSettings settings(boolean enabled, String hookSecret, IpWhitelist allowed) {
        // 推到一个不会有人监听的端口：只看转推有没有建立，不需要真的推出去
        return new ForwardSettings(enabled, "http://127.0.0.1:1", "api-secret", hookSecret, "", allowed,
                "http://10.0.0.1:8086", "live", "rtmp://127.0.0.1:9/{app}/{stream}", EnumSet.of(ForwardFormat.FLV),
                "", "", "", StreamType.SUB, false, GRACE, Duration.ofMinutes(60));
    }

    private String token() {
        return tokens.issue(ID, PlayTokenService.Scope.FORWARD).token();
    }

    private static HookEvent event(String app, String stream, String params) {
        return new HookEvent("zlm-1", app, stream, "__defaultVhost__", "rtmp", params, "192.168.1.20", "conn-1");
    }

    private void publish() {
        assertThat(streams.claim(TERMINAL, 1, IngestRoute.SHARED, new Publisher() {
            @Override
            public String remoteAddress() {
                return "10.0.0.9:50000";
            }

            @Override
            public boolean sendAudio(int payloadType, byte[] payload) {
                return true;
            }

            @Override
            public void kick(String reason) {
            }
        })).isPresent();
    }

    private void tick(Duration d) {
        clock.advance(d);
        streams.sweep();
        manager.sweep();
    }

    @Nested
    class Authentication {

        @Test
        void requiresTheConfiguredSecretAndAnAllowedSourceIp() {
            assertThat(hooks.authenticated(HOOK_SECRET, "192.168.1.20")).isTrue();
            assertThat(hooks.authenticated("wrong", "192.168.1.20")).isFalse();
            assertThat(hooks.authenticated(null, "192.168.1.20")).isFalse();

            settings.set(settings(true, HOOK_SECRET, IpWhitelist.parse("10.0.0.0/8")));
            assertThat(hooks.authenticated(HOOK_SECRET, "10.1.2.3")).isTrue();
            assertThat(hooks.authenticated(HOOK_SECRET, "192.168.1.20")).isFalse();
        }

        @Test
        void withoutAHookSecretEveryCallbackIsRejected() {
            settings.set(settings(true, "", IpWhitelist.ANY));

            assertThat(hooks.authenticated("", "127.0.0.1")).isFalse();
            assertThat(hooks.authenticated(null, "127.0.0.1")).isFalse();
        }

        @Test
        void unauthenticatedHttpCallbackGets403AndNeverStartsTheTerminal() throws Exception {
            MockMvc mvc = MockMvcBuilders.standaloneSetup(new VideoForwardHookController(hooks, new StaticListableBeanFactory().getBeanProvider(GbHooks.class))).build();
            String body = """
                    {"app":"live","stream":"%s","params":"token=%s","schema":"rtmp","ip":"1.2.3.4"}"""
                    .formatted(STREAM, token());

            mvc.perform(post("/media/forward/hook/on_stream_not_found").contentType(MediaType.APPLICATION_JSON)
                    .content(body)).andExpect(status().isForbidden());
            mvc.perform(post("/media/forward/hook/on_stream_not_found?secret=wrong")
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
            assertThat(gateway.sent()).isEmpty();
            assertThat(manager.holding(ID)).isFalse();

            mvc.perform(post("/media/forward/hook/on_stream_not_found?secret=" + HOOK_SECRET)
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(0));
            assertThat(gateway.commands(DeviceCommand.StartLive.class)).hasSize(1);
        }

        @Test
        void noneReaderReplyCarriesTheCloseFlag() throws Exception {
            MockMvc mvc = MockMvcBuilders.standaloneSetup(new VideoForwardHookController(hooks, new StaticListableBeanFactory().getBeanProvider(GbHooks.class))).build();

            mvc.perform(post("/media/forward/hook/on_stream_none_reader?secret=" + HOOK_SECRET)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"app\":\"live\",\"stream\":\"" + STREAM + "\",\"schema\":\"rtmp\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(0))
                    .andExpect(jsonPath("$.close").value(true));
        }
    }

    @Nested
    class OnDemand {

        @Test
        void streamNotFoundWithAValidTokenStartsTheTerminalAndRelaysOncePublishing() {
            assertThat(hooks.onStreamNotFound(event("live", STREAM, "token=" + token())).code()).isZero();

            assertThat(gateway.commands(DeviceCommand.StartLive.class)).singleElement().satisfies(s -> {
                assertThat(s.channel()).isEqualTo(1);
                assertThat(s.streamType()).isEqualTo(StreamType.SUB.code());
            });
            assertThat(manager.holding(ID)).isTrue();
            assertThat(relay.status(ID)).as("终端还没推上来").isEmpty();

            publish();
            assertThat(relay.status(ID)).as("推上来后转推给 ZLMediaKit").isPresent();
            // 第二个播放器同时触发：共用同一路，不重复下发
            hooks.onStreamNotFound(event("live", STREAM, "token=" + token()));
            assertThat(gateway.commands(DeviceCommand.StartLive.class)).hasSize(1);
        }

        @Test
        void invalidExpiredOrForeignTokensNeverStartTheTerminal() {
            String token = token();
            assertThat(hooks.onStreamNotFound(event("live", STREAM, "")).code()).isNotZero();
            assertThat(hooks.onStreamNotFound(event("live", STREAM, "token=garbage")).code()).isNotZero();
            // 别的通道的令牌、平台播放令牌都不行
            assertThat(hooks.onStreamNotFound(event("live", TERMINAL + "_2", "token=" + token)).code()).isNotZero();
            String playToken = tokens.issue(ID, PlayTokenService.Scope.PLAY).token();
            assertThat(hooks.onStreamNotFound(event("live", STREAM, "token=" + playToken)).code()).isNotZero();

            clock.advance(Duration.ofMinutes(11));
            assertThat(hooks.onStreamNotFound(event("live", STREAM, "token=" + token)).code()).isNotZero();
            assertThat(gateway.sent()).isEmpty();
        }

        @Test
        void otherAppsAreLeftAlone() {
            assertThat(hooks.onStreamNotFound(event("other", STREAM, "")).code()).isZero();
            assertThat(hooks.onPlay(event("other", "anything", "")).code()).isZero();
            assertThat(hooks.onPublish(event("other", "anything", "")).code()).isZero();
            assertThat(hooks.onNoneReader(event("other", STREAM, "")).close()).isFalse();
            assertThat(gateway.sent()).isEmpty();
        }

        @Test
        void disabledForwardingRejectsPlayAndNeverOpens() {
            String token = token();
            settings.set(settings(false, HOOK_SECRET, IpWhitelist.ANY));

            assertThat(hooks.onPlay(event("live", STREAM, "token=" + token)).code()).isNotZero();
            hooks.onStreamNotFound(event("live", STREAM, "token=" + token));
            assertThat(gateway.sent()).isEmpty();
        }

        @Test
        void terminalRefusingTheRequestReleasesTheHold() {
            gateway.respond(c -> CompletableFuture.completedFuture(
                    FakeCommandGateway.reply(CommandReply.Status.FAILURE, null)));

            hooks.onStreamNotFound(event("live", STREAM, "token=" + token()));

            assertThat(manager.holding(ID)).isFalse();
            assertThat(streams.find(ID)).isEmpty();
        }

        @Test
        void playIsAllowedOnlyWithAValidToken() {
            assertThat(hooks.onPlay(event("live", STREAM, "token=" + token())).code()).isZero();
            assertThat(hooks.onPlay(event("live", STREAM, "token=bad")).code()).isNotZero();
            assertThat(hooks.onPlay(event("live", "not-a-vehicle-stream", "token=" + token())).code()).isNotZero();
        }
    }

    @Nested
    class Stopping {

        @BeforeEach
        void watching() {
            hooks.onStreamNotFound(event("live", STREAM, "token=" + token()));
            publish();
            gateway.clear();
        }

        @Test
        void stopsAfterTheGracePeriodOnceZlmReportsNoReaders() {
            assertThat(hooks.onNoneReader(event("live", STREAM, "")).close())
                    .as("平台持有的流先不让 ZLMediaKit 关，宽限期内有人再来直接出画面").isFalse();

            tick(GRACE.minusSeconds(1));
            assertThat(streams.find(ID)).isPresent();
            assertThat(zlm.queries).isZero();

            tick(Duration.ofSeconds(1));
            assertThat(zlm.queries).isEqualTo(1);
            assertThat(manager.holding(ID)).isFalse();
            assertThat(relay.status(ID)).isEmpty();
            assertThat(streams.find(ID)).as("平台里也没人看，立刻关流").isEmpty();
            assertThat(gateway.commands(DeviceCommand.ControlLive.class)).singleElement()
                    .isEqualTo(new DeviceCommand.ControlLive(1, 0, 0, 0));
        }

        @Test
        void keepsTheStreamWhileZlmStillHasReaders() {
            hooks.onNoneReader(event("live", STREAM, ""));
            zlm.readers = Map.of(STREAM, 2);

            tick(GRACE);
            assertThat(manager.holding(ID)).isTrue();
            assertThat(gateway.commands(DeviceCommand.ControlLive.class)).isEmpty();

            zlm.readers = Map.of();
            tick(GRACE);
            assertThat(manager.holding(ID)).isFalse();
        }

        @Test
        void aReturningReaderDuringTheGracePeriodKeepsTheStream() {
            hooks.onNoneReader(event("live", STREAM, ""));
            tick(Duration.ofSeconds(20));
            assertThat(hooks.onPlay(event("live", STREAM, "token=" + token())).code()).isZero();

            tick(Duration.ofSeconds(20));
            assertThat(manager.holding(ID)).as("on_play 把持有期顺延了").isTrue();
            assertThat(zlm.queries).isZero();
        }

        @Test
        void unreachableZlmCountsAsNoReaders() {
            zlm.failure = new BizException(MediaError.ZLM_FAILED, "down");
            hooks.onNoneReader(event("live", STREAM, ""));

            tick(GRACE);

            assertThat(manager.holding(ID)).isFalse();
            assertThat(streams.find(ID)).isEmpty();
        }

        @Test
        void platformViewersKeepTheTerminalStreamingAfterForwardingStops() {
            var lease = streams.attachViewer(ID, new Sink());
            hooks.onNoneReader(event("live", STREAM, ""));

            tick(GRACE);

            assertThat(manager.holding(ID)).isFalse();
            assertThat(relay.status(ID)).as("不再推给 ZLMediaKit").isEmpty();
            assertThat(streams.find(ID)).as("平台里还有人在看").isPresent();
            assertThat(gateway.commands(DeviceCommand.ControlLive.class)).isEmpty();
            lease.close();
        }

        @Test
        void streamClosedElsewhereDropsTheHold() {
            streams.close(ID, CloseReason.PUBLISHER_GONE);

            tick(Duration.ofSeconds(2));

            assertThat(manager.holding(ID)).isFalse();
            assertThat(hooks.onNoneReader(event("live", STREAM, "")).close())
                    .as("平台不再持有，让 ZLMediaKit 关掉").isTrue();
        }

        @Test
        void turningForwardingOffReleasesEverything() {
            settings.set(settings(false, HOOK_SECRET, IpWhitelist.ANY));

            tick(Duration.ofSeconds(2));

            assertThat(manager.holds()).isEmpty();
            assertThat(streams.find(ID)).isEmpty();
        }
    }

    @Nested
    class Publishing {

        @Test
        void onlySignedPushesAreAcceptedUnderThePlatformApp() {
            String sign = ForwardUrls.sign(HOOK_SECRET, "live", STREAM);

            assertThat(hooks.onPublish(event("live", STREAM, "sign=" + sign)).code()).isZero();
            assertThat(hooks.onPublish(event("live", STREAM, "")).code()).isNotZero();
            assertThat(hooks.onPublish(event("live", TERMINAL + "_2", "sign=" + sign)).code()).isNotZero();
            assertThat(hooks.onPublish(event("live", "free-name", "sign=" + sign)).code()).isNotZero();
        }

        @Test
        void thePlatformsOwnPushUrlPassesItsOwnCheck() {
            String push = ForwardUrls.pushUrl(settings.get(), ID);
            String params = push.substring(push.indexOf('?') + 1);

            assertThat(hooks.onPublish(event("live", STREAM, params)).code()).isZero();
        }
    }

    /** 假的 ZLMediaKit 接口：只实现查观看人数。 */
    static final class FakeZlm extends ZlmClient {
        volatile Map<String, Integer> readers = Map.of();
        volatile BizException failure;
        volatile int queries;

        FakeZlm() {
            super(null, null);
        }

        @Override
        public Map<String, Integer> readers(String apiUrl, String secret, String app) {
            queries++;
            if (failure != null) {
                throw failure;
            }
            return readers;
        }
    }

    static final class Sink implements MediaStream.Subscriber {
        @Override
        public boolean write(ByteBuf data) {
            data.release();
            return true;
        }

        @Override
        public void close() {
        }

        @Override
        public String id() {
            return "sink";
        }
    }
}

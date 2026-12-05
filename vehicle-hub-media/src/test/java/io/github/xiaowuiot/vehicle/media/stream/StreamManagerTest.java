package io.github.xiaowuiot.vehicle.media.stream;

import io.github.xiaowuiot.protocol.jt1078.media.MediaStream;
import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.media.MediaError;
import io.github.xiaowuiot.vehicle.media.support.FakeCommandGateway;
import io.github.xiaowuiot.vehicle.media.support.MutableClock;
import io.netty.buffer.ByteBuf;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StreamManagerTest {

    private static final String TERMINAL = "13800138000";
    private static final Duration GRACE = Duration.ofSeconds(30);
    private static final Duration PUBLISH = Duration.ofSeconds(20);

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-04T08:00:00Z"));
    private final FakeCommandGateway gateway = new FakeCommandGateway();
    private final List<String> events = new ArrayList<>();
    private StreamManager manager;

    @BeforeEach
    void setUp() {
        var endpoint = new MediaEndpoint("10.0.0.1", 0);
        endpoint.bound(7810, 0);
        var signaling = new StreamSignaling(() -> gateway, endpoint, ZoneId.of("Asia/Shanghai"), Duration.ofSeconds(10),
                Runnable::run);
        manager = new StreamManager(signaling, clock, new StreamManager.Limits(GRACE, PUBLISH, 3, 2),
                List.of(new StreamListener() {
                    @Override
                    public void onPublish(StreamSession session) {
                        events.add("publish " + session.id());
                    }

                    @Override
                    public void onClosed(StreamSession session, CloseReason reason) {
                        events.add("closed " + session.id() + " " + reason);
                    }
                }));
    }

    private StreamSpec.Live live(int channel) {
        return new StreamSpec.Live(TERMINAL, channel, StreamType.SUB, true);
    }

    private void tick(Duration d) {
        clock.advance(d);
        manager.sweep();
    }

    @Nested
    class OnDemandAndReferenceCounting {

        @Test
        void sameStreamIsRequestedFromTerminalOnlyOnce() {
            var first = manager.open(live(1));
            var second = manager.open(live(1));

            assertThat(first.created()).isTrue();
            assertThat(second.created()).isFalse();
            assertThat(second.session()).isSameAs(first.session());
            List<DeviceCommand.StartLive> starts = gateway.commands(DeviceCommand.StartLive.class);
            assertThat(starts).singleElement().satisfies(s -> {
                assertThat(s.host()).isEqualTo("10.0.0.1");
                assertThat(s.tcpPort()).isEqualTo(7810);
                assertThat(s.channel()).isEqualTo(1);
                assertThat(s.dataType()).isZero();
                assertThat(s.streamType()).isEqualTo(1);
            });
            assertThat(first.session().phase()).isInstanceOf(StreamPhase.Awaiting.class);
        }

        @Test
        void talkCannotPiggybackOnAVideoStreamOfTheSameChannelAndViceVersa() {
            var video = manager.open(live(1));

            assertThatThrownBy(() -> manager.open(new StreamSpec.Talk(TERMINAL, 1)))
                    .isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.getError()).isEqualTo(CommonError.CONFLICT));
            manager.open(new StreamSpec.Talk(TERMINAL, 2));
            assertThatThrownBy(() -> manager.open(live(2))).isInstanceOf(BizException.class);

            assertThat(manager.find(video.session().id())).containsSame(video.session());
            assertThat(gateway.commands(DeviceCommand.StartLive.class)).extracting(DeviceCommand.StartLive::dataType)
                    .containsExactly(0, 2);
        }

        @Test
        void closesAfterGracePeriodWhenLastViewerLeaves() {
            StreamId id = manager.open(live(1)).session().id();
            publish(id);
            ViewerLease a = manager.attachViewer(id, new Recorder());
            ViewerLease b = manager.attachViewer(id, new Recorder());
            assertThat(manager.find(id).orElseThrow().viewers()).isEqualTo(2);

            a.close();
            a.close(); // 重复归还无副作用
            tick(Duration.ofMinutes(5));
            assertThat(manager.find(id)).isPresent();

            b.close();
            tick(GRACE.minusSeconds(1));
            assertThat(manager.find(id)).as("宽限期内不关").isPresent();
            assertThat(gateway.commands(DeviceCommand.ControlLive.class)).isEmpty();

            tick(Duration.ofSeconds(1));
            assertThat(manager.find(id)).isEmpty();
            assertThat(gateway.commands(DeviceCommand.ControlLive.class)).singleElement()
                    .isEqualTo(new DeviceCommand.ControlLive(1, 0, 0, 0));
            assertThat(events).contains("closed " + id + " IDLE");
        }

        @Test
        void viewerReturningWithinGraceKeepsStreamOpen() {
            StreamId id = manager.open(live(1)).session().id();
            publish(id);
            manager.attachViewer(id, new Recorder()).close();

            tick(Duration.ofSeconds(25));
            ViewerLease back = manager.attachViewer(id, new Recorder());
            tick(Duration.ofSeconds(25));
            assertThat(manager.find(id)).isPresent();

            back.close();
            tick(GRACE);
            assertThat(manager.find(id)).isEmpty();
            assertThat(gateway.commands(DeviceCommand.ControlLive.class)).hasSize(1);
        }

        @Test
        void streamNobodyConnectsToIsClosedAfterGrace() {
            StreamId id = manager.open(live(1)).session().id();
            publish(id);

            tick(GRACE);
            assertThat(manager.find(id)).isEmpty();
            assertThat(gateway.commands(DeviceCommand.ControlLive.class)).hasSize(1);
        }

        @Test
        void releaseClosesImmediatelyOnlyWhenNobodyIsWatching() {
            StreamId id = manager.open(live(1)).session().id();
            publish(id);
            ViewerLease lease = manager.attachViewer(id, new Recorder());

            assertThat(manager.release(id)).isEqualTo(1);
            assertThat(manager.find(id)).isPresent();

            lease.close();
            assertThat(manager.release(id)).isZero();
            assertThat(manager.find(id)).isEmpty();
            assertThat(gateway.commands(DeviceCommand.ControlLive.class)).hasSize(1);
        }

        @Test
        void closingStreamDisconnectsViewers() {
            StreamId id = manager.open(live(1)).session().id();
            Recorder viewer = new Recorder();
            manager.attachViewer(id, viewer);

            manager.close(id, CloseReason.STOPPED);

            assertThat(viewer.closed).isTrue();
            assertThatThrownBy(() -> manager.attachViewer(id, new Recorder()))
                    .isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.getError()).isEqualTo(MediaError.STREAM_NOT_FOUND));
        }

        @Test
        void enforcesViewerAndStreamLimits() {
            StreamId id = manager.open(live(1)).session().id();
            manager.attachViewer(id, new Recorder());
            manager.attachViewer(id, new Recorder());
            assertThatThrownBy(() -> manager.attachViewer(id, new Recorder()))
                    .isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.getError()).isEqualTo(MediaError.TOO_MANY_VIEWERS));

            manager.open(live(2));
            manager.open(live(3));
            assertThatThrownBy(() -> manager.open(live(4)))
                    .isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.getError()).isEqualTo(MediaError.TOO_MANY_STREAMS));
        }

        @Test
        void talkCountsAsViewerAndClosesWithCloseTalkCommand() {
            StreamSession s = manager.open(new StreamSpec.Talk(TERMINAL, 36)).session();
            assertThat(gateway.commands(DeviceCommand.StartLive.class)).singleElement()
                    .satisfies(c -> assertThat(c.dataType()).isEqualTo(2));
            publish(s.id());
            ViewerLease talk = manager.attachTalker(s.id(), new Recorder());
            assertThat(s.viewers()).isEqualTo(1);

            talk.close();
            tick(GRACE);
            assertThat(gateway.commands(DeviceCommand.ControlLive.class)).singleElement()
                    .isEqualTo(new DeviceCommand.ControlLive(36, 4, 0, 0));
        }
    }

    @Nested
    class Failures {

        @Test
        void terminalThatNeverPublishesTimesOut() {
            StreamId id = manager.open(live(1)).session().id();
            Recorder waiting = new Recorder();
            manager.attachViewer(id, waiting);

            tick(PUBLISH.minusSeconds(1));
            assertThat(manager.find(id)).isPresent();
            tick(Duration.ofSeconds(1));

            assertThat(manager.find(id)).isEmpty();
            assertThat(waiting.closed).as("等着看的人被断开，页面提示失败").isTrue();
            assertThat(events).contains("closed " + id + " PUBLISH_TIMEOUT");
            assertThat(gateway.commands(DeviceCommand.ControlLive.class)).as("终端可能晚点才推，也让它停").hasSize(1);
        }

        @Test
        void rejectedStartClosesStreamWithoutStopCommand() {
            gateway.respond(c -> CompletableFuture.completedFuture(
                    FakeCommandGateway.reply(CommandReply.Status.UNSUPPORTED, null)));

            StreamSession s = manager.open(live(1)).session();

            assertThat(s.closed()).isTrue();
            assertThat(s.started()).isCompletedWithValueMatching(r -> !r.success());
            assertThat(manager.find(s.id())).isEmpty();
            assertThat(gateway.commands(DeviceCommand.ControlLive.class)).isEmpty();
        }

        @Test
        void offlineTerminalFailsTheStart() {
            gateway.respond(c -> CompletableFuture.failedFuture(new BizException(CommonError.DEVICE_OFFLINE)));

            StreamSession s = manager.open(live(1)).session();

            assertThat(s.started()).isCompletedExceptionally();
            assertThat(manager.streamCount()).isZero();
        }

        @Test
        void pendingStartIsSharedByAllRequesters() {
            var reply = new CompletableFuture<CommandReply>();
            gateway.respond(c -> reply);

            StreamSession a = manager.open(live(1)).session();
            StreamSession b = manager.open(live(1)).session();
            assertThat(b.started()).isNotDone();

            reply.complete(FakeCommandGateway.reply(CommandReply.Status.SUCCESS, null));
            assertThat(a.started()).isCompleted();
            assertThat(b.started()).isCompleted();
            assertThat(gateway.commands(DeviceCommand.StartLive.class)).hasSize(1);
        }
    }

    @Nested
    class PublishAuthorization {

        @Test
        void onlyRequestedTerminalAndChannelMayPublish() {
            manager.open(live(1));

            assertThat(manager.claim("013800138001", 1, IngestRoute.SHARED, new FakePublisher())).isEmpty();
            assertThat(manager.claim("013800138000", 2, IngestRoute.SHARED, new FakePublisher())).isEmpty();
            // BCD 里补位的前导 0 不影响匹配
            assertThat(manager.claim("013800138000", 1, IngestRoute.SHARED, new FakePublisher())).isPresent();
            assertThat(events).containsExactly("publish 13800138000-1-live");
        }

        @Test
        void closedStreamCannotBeClaimed() {
            StreamId id = manager.open(live(1)).session().id();
            manager.close(id, CloseReason.STOPPED);

            assertThat(manager.claim(TERMINAL, 1, IngestRoute.SHARED, new FakePublisher())).isEmpty();
        }

        @Test
        void sharedPortPrefersTheStreamThatIsWaiting() {
            manager.open(live(1));
            publish(StreamId.live(TERMINAL, 1));
            manager.open(playback(1));

            var claimed = manager.claim(TERMINAL, 1, IngestRoute.SHARED, new FakePublisher());

            assertThat(claimed).map(StreamSession::id).contains(StreamId.playback(TERMINAL, 1));
        }

        @Test
        void dedicatedPortsOnlyAcceptTheirKind() {
            manager.open(playback(1));

            assertThat(manager.claim(TERMINAL, 1, IngestRoute.LIVE_ONLY, new FakePublisher())).isEmpty();
            assertThat(manager.claim(TERMINAL, 1, IngestRoute.PLAYBACK_ONLY, new FakePublisher())).isPresent();
        }

        @Test
        void newPublisherKicksTheOldOne() {
            StreamId id = manager.open(live(1)).session().id();
            FakePublisher old = publish(id);
            FakePublisher replacement = publish(id);

            assertThat(old.kicked).isTrue();
            assertThat(replacement.kicked).isFalse();
            // 旧连接随后断开：已经不是当前推流者，流不受影响
            manager.publisherGone(manager.find(id).orElseThrow(), old);
            assertThat(manager.find(id).orElseThrow().publishing()).isTrue();
        }

        @Test
        void liveStreamWaitsForReconnectWhileSomeoneWatches() {
            StreamId id = manager.open(live(1)).session().id();
            FakePublisher first = publish(id);
            manager.attachViewer(id, new Recorder());

            manager.publisherGone(manager.find(id).orElseThrow(), first);
            assertThat(manager.find(id).orElseThrow().phase())
                    .isInstanceOfSatisfying(StreamPhase.Awaiting.class, a -> assertThat(a.reconnect()).isTrue());

            publish(id);
            assertThat(manager.find(id).orElseThrow().publishing()).isTrue();

            manager.publisherGone(manager.find(id).orElseThrow(), currentPublisher(id));
            tick(PUBLISH);
            assertThat(manager.find(id)).as("重连超时").isEmpty();
        }

        @Test
        void playbackEndsWhenTerminalDisconnects() {
            StreamId id = manager.open(playback(1)).session().id();
            FakePublisher p = publish(id);
            manager.attachViewer(id, new Recorder());

            manager.publisherGone(manager.find(id).orElseThrow(), p);

            assertThat(manager.find(id)).isEmpty();
            assertThat(events).contains("closed " + id + " PLAYBACK_FINISHED");
            assertThat(gateway.commands(DeviceCommand.ControlPlayback.class)).as("终端已经放完，不用再发 0x9202").isEmpty();
        }

        @Test
        void newPlaybackReplacesTheSegmentBeingPlayed() {
            StreamSession first = manager.open(playback(1)).session();
            FakePublisher p = publish(first.id());

            StreamSession second = manager.open(playback(1)).session();

            assertThat(second).isNotSameAs(first);
            assertThat(first.closed()).isTrue();
            assertThat(p.kicked).isTrue();
            assertThat(gateway.commands(DeviceCommand.StartPlayback.class)).hasSize(2)
                    .allSatisfy(c -> assertThat(c.startTime()).isEqualTo("261204160000"));
            assertThat(gateway.commands(DeviceCommand.ControlPlayback.class)).isEmpty();
        }
    }

    @Test
    void shutdownClosesEverythingAndTellsTerminals() {
        manager.open(live(1));
        manager.open(playback(2));

        manager.shutdown();

        assertThat(manager.streamCount()).isZero();
        assertThat(gateway.commands(DeviceCommand.ControlLive.class)).hasSize(1);
        assertThat(gateway.commands(DeviceCommand.ControlPlayback.class)).singleElement()
                .satisfies(c -> assertThat(c.command()).isEqualTo(2));
        assertThatThrownBy(() -> manager.open(live(1))).isInstanceOf(BizException.class);
    }

    // ---------------- 工具 ----------------

    private StreamSpec.Playback playback(int channel) {
        Instant start = Instant.parse("2026-12-04T08:00:00Z");
        return new StreamSpec.Playback(TERMINAL, channel, 0, 0, 0, 0, 0, start, start.plusSeconds(600));
    }

    private FakePublisher publish(StreamId id) {
        FakePublisher p = new FakePublisher();
        assertThat(manager.claim("0" + id.terminalId(), id.channel(), IngestRoute.SHARED, p)).isPresent();
        return p;
    }

    private Publisher currentPublisher(StreamId id) {
        return manager.find(id).orElseThrow().publisher().orElseThrow();
    }

    static final class FakePublisher implements Publisher {
        boolean kicked;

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
            kicked = true;
        }
    }

    static final class Recorder implements MediaStream.Subscriber {
        boolean closed;

        @Override
        public boolean write(ByteBuf data) {
            data.release();
            return true;
        }

        @Override
        public void close() {
            closed = true;
        }

        @Override
        public String id() {
            return "recorder";
        }
    }
}

package io.github.xiaowuiot.vehicle.integration.forward;

import io.github.xiaowuiot.vehicle.integration.support.OutboundGuard;
import io.github.xiaowuiot.protocol.codec.session.Session;
import io.github.xiaowuiot.protocol.jt808.Jt808Message;
import io.github.xiaowuiot.protocol.jt808.Jt808Version;
import io.github.xiaowuiot.protocol.jt808.MessageId;
import io.github.xiaowuiot.protocol.jt808.body.Location;
import io.github.xiaowuiot.protocol.jt808.body.LocationBatch;
import io.github.xiaowuiot.protocol.jt808.body.LocationQueryResponse;
import io.github.xiaowuiot.protocol.jt808.body.TextMessage;
import io.github.xiaowuiot.protocol.jt808.server.InMemoryAuthService;
import io.github.xiaowuiot.protocol.jt808.server.Jt808Server;
import io.github.xiaowuiot.vehicle.core.command.CommandGateway;
import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.integration.IntegrationProperties;
import io.github.xiaowuiot.vehicle.integration.TestSupport;
import io.github.xiaowuiot.vehicle.integration.support.IntegrationTasks;
import io.github.xiaowuiot.vehicle.integration.support.NettyResources;
import io.github.xiaowuiot.vehicle.integration.support.VehicleScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * 808 转发端到端：用协议库起一个假的上游 808 平台，平台代替终端注册、鉴权、转发位置、补传断线缓存，
 * 并把上游下发的指令转给终端、把终端应答按上游流水号回过去。
 */
class ForwardEndToEndTest {

    private static final DeviceRef CAR = new DeviceRef(Frames.PHONE, 1L, 100L, "粤B12345", 2, null, 7L);

    private final InMemoryAuthService upstreamAuth = new InMemoryAuthService();
    private final List<Jt808Message> upstreamReceived = new CopyOnWriteArrayList<>();
    private final List<DeviceCommand> gatewayCommands = new CopyOnWriteArrayList<>();
    private final Map<String, String> authCodes = new ConcurrentHashMap<>();
    private Jt808Server upstream;
    private NettyResources netty;
    private IntegrationTasks tasks;
    private ForwardRuntime runtime;
    private volatile java.util.function.Function<DeviceCommand, CompletableFuture<CommandReply>> gatewayBehaviour;

    @BeforeEach
    void setUp() throws Exception {
        int port = TestSupport.freePort();
        upstream = Jt808Server.builder().port(port).bindAddress("127.0.0.1").authService(upstreamAuth)
                .listener((Session s, Jt808Message m) -> {
                    upstreamReceived.add(m);
                    return CompletableFuture.completedFuture(null);
                }).build();
        upstream.start();
        netty = new NettyResources(1);
        tasks = new IntegrationTasks();

        ForwardStore store = new ForwardStore() {
            @Override
            public Optional<String> authCode(long targetId, String terminalId) {
                return Optional.ofNullable(authCodes.get(targetId + "/" + terminalId));
            }

            @Override
            public void saveAuthCode(long targetId, String terminalId, String authCode) {
                authCodes.put(targetId + "/" + terminalId, authCode);
            }

            @Override
            public void clearAuthCode(long targetId, String terminalId) {
                authCodes.remove(targetId + "/" + terminalId);
            }

            @Override
            public Optional<TerminalProfiles.Profile> profile(String terminalId) {
                return Optional.of(new TerminalProfiles.Profile(terminalId, 2013, 44, 300, "MAKER", "MODEL-X", "D000001",
                        2, "粤B12345"));
            }
        };
        CommandGateway gateway = new CommandGateway() {
            @Override
            public CompletableFuture<CommandReply> send(String terminalId, DeviceCommand command, Duration timeout) {
                gatewayCommands.add(command);
                return gatewayBehaviour.apply(command);
            }

            @Override
            public boolean sendOnly(String terminalId, DeviceCommand command) {
                return true;
            }
        };
        IntegrationProperties.Forward props = new IntegrationProperties.Forward();
        props.setReconnectInitial(Duration.ofMillis(100));
        var ctx = new ForwardSpec.Context(netty.group(), props, Clock.systemUTC(), tasks, store, () -> gateway,
                OutboundGuard.permitAll());
        var spec = new ForwardSpec.Target(5, "上游", "127.0.0.1", port, ForwardVersion.FOLLOW, 30, 100,
                VehicleScope.all(false), 0);
        runtime = new ForwardRuntime(spec, ctx);
    }

    @AfterEach
    void tearDown() {
        runtime.close("测试结束");
        upstream.stop();
        tasks.close();
        netty.close();
    }

    private void terminalSends(int msgId, int serial, Object body) {
        byte[] raw = Jt808Frames.unescape(Frames.wire(Frames.raw(Jt808Version.V2013, msgId, serial, body)));
        runtime.onFrame(CAR, raw, msgId, Instant.now(), id -> Jt808Version.V2013);
    }

    @Test
    void registersAuthenticatesForwardsAndReplaysCache() throws Exception {
        // 终端的第一帧到来时上游还没连上：建链路，这个位置先缓存
        terminalSends(MessageId.LOCATION, 1, Frames.location(22.54, 114.05, 1));
        UpstreamLink link = runtime.link(Frames.PHONE);
        assertThat(link).isNotNull();

        // 平台代替终端注册（用终端报过的注册信息）→ 鉴权码存库 → 鉴权上线
        await().atMost(Duration.ofSeconds(10)).until(() -> link.state() == ForwardLinkStatus.State.ONLINE);
        assertThat(upstreamAuth.registerInfo(Frames.PHONE)).isNotNull();
        assertThat(upstreamAuth.registerInfo(Frames.PHONE).getMakerId()).isEqualTo("MAKER");
        assertThat(upstreamAuth.registerInfo(Frames.PHONE).getPlate()).isEqualTo("粤B12345");
        assertThat(authCodes).containsKey("5/" + Frames.PHONE);
        assertThat(upstream.getSessions().get(Frames.PHONE)).isNotNull();

        // 断线期间缓存的位置用 0x0704 盲区补报补上
        await().atMost(Duration.ofSeconds(5)).until(() -> upstreamReceived.stream()
                .anyMatch(m -> m.getMsgId() == MessageId.LOCATION_BATCH));
        LocationBatch batch = upstreamReceived.stream().filter(m -> m.getMsgId() == MessageId.LOCATION_BATCH)
                .findFirst().orElseThrow().getBody();
        assertThat(batch.isBlindArea()).isTrue();
        assertThat(batch.getLocations()).singleElement().satisfies(l -> assertThat(l.getLatitude()).isEqualTo(22.54));

        // 在线后的位置原样转发，附加信息（里程）也带过去
        terminalSends(MessageId.LOCATION, 2, Frames.location(22.55, 114.06, 2));
        await().atMost(Duration.ofSeconds(5)).until(() -> upstreamReceived.stream()
                .anyMatch(m -> m.getMsgId() == MessageId.LOCATION));
        Location live = upstreamReceived.stream().filter(m -> m.getMsgId() == MessageId.LOCATION).findFirst()
                .orElseThrow().getBody();
        assertThat(live.getLatitude()).isEqualTo(22.55);
        assertThat(live.getMileageKm()).isEqualTo(1234.5);
        assertThat(link.status().forwarded()).isEqualTo(1);
        assertThat(link.status().replayed()).isEqualTo(1);

        // 注册、鉴权这类终端和本平台之间的消息不转发
        terminalSends(MessageId.HEARTBEAT, 3, null);
        assertThat(link.status().forwarded()).isEqualTo(2);
    }

    @Test
    void upstreamCommandsReachTerminalAndRepliesUseUpstreamSerial() throws Exception {
        terminalSends(MessageId.HEARTBEAT, 1, null);
        UpstreamLink link = runtime.link(Frames.PHONE);
        await().atMost(Duration.ofSeconds(10)).until(() -> link.state() == ForwardLinkStatus.State.ONLINE);

        // 文本下发：终端回通用应答 → 平台按上游的流水号、消息 ID 回 0x0001
        gatewayBehaviour = c -> CompletableFuture.completedFuture(new CommandReply(Frames.PHONE, 0x8300,
                MessageId.TERMINAL_GENERAL_RESPONSE, CommandReply.Status.SUCCESS, null, Instant.now()));
        Jt808Message reply = upstream.getCommandSender().send(Frames.PHONE, MessageId.TEXT_MESSAGE,
                new TextMessage(TextMessage.FLAG_DISPLAY, "上游下发的文本"), 5, TimeUnit.SECONDS).get(6, TimeUnit.SECONDS);
        assertThat(reply.getMsgId()).isEqualTo(MessageId.TERMINAL_GENERAL_RESPONSE);
        DeviceCommand.Raw raw = (DeviceCommand.Raw) gatewayCommands.getFirst();
        assertThat(raw.messageId()).isEqualTo(MessageId.TEXT_MESSAGE);
        assertThat(((TextMessage) raw.body()).getText()).isEqualTo("上游下发的文本");

        // 位置查询：终端的 0x0201 专用应答原样回给上游，应答流水号换成上游的
        gatewayBehaviour = c -> {
            CompletableFuture<CommandReply> f = new CompletableFuture<>();
            Thread.ofVirtual().start(() -> {
                // 模拟接入层：终端应答（应答的是本平台的流水号 555），原始帧经总线到达
                terminalSends(MessageId.LOCATION_QUERY_RESPONSE, 9, new LocationQueryResponse(555,
                        Frames.location(22.6, 114.1, 9)));
                f.complete(new CommandReply(Frames.PHONE, 0x8201, MessageId.LOCATION_QUERY_RESPONSE,
                        CommandReply.Status.SUCCESS, Map.of(), Instant.now()));
            });
            return f;
        };
        Jt808Message query = upstream.getCommandSender().send(Frames.PHONE, MessageId.LOCATION_QUERY, null, 5,
                TimeUnit.SECONDS).get(6, TimeUnit.SECONDS);
        assertThat(query.getMsgId()).isEqualTo(MessageId.LOCATION_QUERY_RESPONSE);
        LocationQueryResponse body = query.getBody();
        assertThat(body.getLocation().getLatitude()).isEqualTo(22.6);
    }
}

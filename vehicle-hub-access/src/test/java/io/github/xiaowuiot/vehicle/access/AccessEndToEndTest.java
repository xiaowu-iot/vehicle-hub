package io.github.xiaowuiot.vehicle.access;

import io.github.xiaowuiot.protocol.adas.ActiveSafetyExtension;
import io.github.xiaowuiot.protocol.adas.AdasAlarm;
import io.github.xiaowuiot.protocol.adas.AlarmMark;
import io.github.xiaowuiot.protocol.adas.AttachmentBodies;
import io.github.xiaowuiot.protocol.adas.FileChunkEncoder;
import io.github.xiaowuiot.protocol.adas.SafetyAlarm;
import io.github.xiaowuiot.protocol.gb32960.Gb32960;
import io.github.xiaowuiot.protocol.gb32960.GbFrame;
import io.github.xiaowuiot.protocol.gb32960.GbFrameDecoder;
import io.github.xiaowuiot.protocol.gb32960.GbFrameEncoder;
import io.github.xiaowuiot.protocol.gb32960.Hj1322;
import io.github.xiaowuiot.protocol.jt1078.Jt1078Bodies;
import io.github.xiaowuiot.protocol.jt808.Jt808Header;
import io.github.xiaowuiot.protocol.jt808.Jt808Message;
import io.github.xiaowuiot.protocol.jt808.Jt808Version;
import io.github.xiaowuiot.protocol.jt808.MessageId;
import io.github.xiaowuiot.protocol.jt808.body.Auth;
import io.github.xiaowuiot.protocol.jt808.body.GeneralResponse;
import io.github.xiaowuiot.protocol.jt808.body.Jt808Body;
import io.github.xiaowuiot.protocol.jt808.body.Location;
import io.github.xiaowuiot.protocol.jt808.body.LocationQueryResponse;
import io.github.xiaowuiot.protocol.jt808.body.Register;
import io.github.xiaowuiot.protocol.jt808.body.RegisterResponse;
import io.github.xiaowuiot.protocol.jt808.body.TextMessage;
import io.github.xiaowuiot.protocol.jt808.codec.Jt808Codecs;
import io.github.xiaowuiot.vehicle.access.adas.AdasAccessConfiguration;
import io.github.xiaowuiot.vehicle.access.adas.AlarmKeys;
import io.github.xiaowuiot.vehicle.access.adas.AttachmentAccessServer;
import io.github.xiaowuiot.vehicle.access.energy.EnergyAccessConfiguration;
import io.github.xiaowuiot.vehicle.access.energy.EnergyAccessServer;
import io.github.xiaowuiot.vehicle.access.jt808.Jt808AccessConfiguration;
import io.github.xiaowuiot.vehicle.access.jt808.Jt808AccessServer;
import io.github.xiaowuiot.vehicle.core.command.CommandGateway;
import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.config.CoreAutoConfiguration;
import io.github.xiaowuiot.vehicle.core.device.DeviceAuthenticator;
import io.github.xiaowuiot.vehicle.core.device.Protocol;
import io.github.xiaowuiot.vehicle.core.device.RawMessageLog;
import io.github.xiaowuiot.vehicle.core.device.SessionRegistry;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.AttachmentReceived;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.CommandReplied;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.DeviceConnected;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.DeviceDisconnected;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.EnergyReported;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.LocationReported;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.RawFrameReceived;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.SafetyAlarmReported;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.core.storage.FileStore;
import io.github.xiaowuiot.vehicle.core.storage.LocalFileStore;
import io.netty.bootstrap.Bootstrap;
import io.netty.buffer.ByteBufUtil;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioSocketChannel;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.LIST;

/**
 * 真 TCP 端到端：按接入角色装配整个模块，用协议库的编码器扮演终端连上来。
 * <pre>
 * 808：注册 → 鉴权 → 上线事件 → 位置（含主动安全报警）→ 自动下发 0x9208 → 附件服务收齐文件
 *      → 文本下发拿到应答 → 位置查询 → 超时 / 离线 → 平台主动断开
 * 32960：登入应答 → 实时数据 → 新能源事件 + 位置事件
 * 附件：存储失败 → 终端整个重传；存储完成之前不回「完成」
 * </pre>
 */
class AccessEndToEndTest {

    private static final String TERMINAL = TestSupport.TERMINAL;
    private static final String VIN = "LSVAU2180N2123456";
    private static final Duration WAIT = Duration.ofSeconds(10);
    private static final LocalDateTime BEIJING = LocalDateTime.of(2026, 12, 4, 9, 30);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static EventLoopGroup clientGroup;

    @TempDir
    Path dataDir;

    @BeforeAll
    static void startClients() {
        clientGroup = new MultiThreadIoEventLoopGroup(2, NioIoHandler.newFactory());
    }

    @AfterAll
    static void stopClients() {
        clientGroup.shutdownGracefully(0, 1, TimeUnit.SECONDS).syncUninterruptibly();
    }

    @Test
    void jt808AndGb32960OverRealTcp() throws Exception {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(CoreAutoConfiguration.class, AccessAutoConfiguration.class))
                .withUserConfiguration(AccessConfiguration.class, Jt808AccessConfiguration.class,
                        AdasAccessConfiguration.class, EnergyAccessConfiguration.class)
                .withPropertyValues(
                        "vh.data-dir=" + dataDir.toString().replace('\\', '/'),
                        "vh.public-host=127.0.0.1",
                        // 端口都由系统分配，启动后从接入服务取实际端口
                        "vh.access.jt808.port=0",
                        "vh.access.adas.port=0",
                        "vh.access.gb32960.port=0",
                        "vh.access.hj1239.enabled=false",
                        "vh.access.hj1322.enabled=false")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(DeviceAuthenticator.class);
                    List<HubEvent> events = new CopyOnWriteArrayList<>();
                    context.getBean(EventBus.class).subscribe(EventBus.Spec.of("e2e-test"), events::add);

                    int adasPort = context.getBean(AttachmentAccessServer.class).port();
                    assertThat(adasPort).isPositive();
                    jt808Flow(context.getBean(CommandGateway.class), context.getBean(SessionRegistry.class),
                            context.getBean(RawMessageLog.class), context.getBean(FileStore.class), events,
                            context.getBean(Jt808AccessServer.class).port(), adasPort);
                    gb32960Flow(events, context.getBean(EnergyAccessServer.class).port());
                });
    }

    /** HJ 1322 走真实 TCP：GB 17691 帧头，平台不应答，实时数据进事件和轨迹。 */
    @Test
    void hj1322OverRealTcp() throws Exception {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(CoreAutoConfiguration.class, AccessAutoConfiguration.class))
                .withUserConfiguration(AccessConfiguration.class, EnergyAccessConfiguration.class)
                .withPropertyValues(
                        "vh.data-dir=" + dataDir.toString().replace('\\', '/'),
                        "vh.public-host=127.0.0.1",
                        "vh.access.gb32960.enabled=false",
                        "vh.access.hj1239.enabled=false",
                        "vh.access.hj1322.port=0")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    List<HubEvent> events = new CopyOnWriteArrayList<>();
                    context.getBean(EventBus.class).subscribe(EventBus.Spec.of("e2e-hj1322"), events::add);
                    hj1322Flow(events, context.getBean(EnergyAccessServer.class).port());
                });
    }

    /**
     * 附件先存储、后回「完成」：存储失败时终端收到「补传整个文件」，不能收到「完成」（终端收到完成就删文件了）；
     * 存储慢的时候，存好之前不回「完成」。
     */
    @Test
    void attachmentIsAcknowledgedOnlyAfterStoredAndResentWhenStorageFails() throws Exception {
        FlakyFileStore store = new FlakyFileStore(new LocalFileStore(dataDir.resolve("files"), ZONE));
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(CoreAutoConfiguration.class, AccessAutoConfiguration.class))
                .withUserConfiguration(AccessConfiguration.class, AdasAccessConfiguration.class)
                .withBean(FileStore.class, () -> store)
                .withPropertyValues(
                        "vh.data-dir=" + dataDir.toString().replace('\\', '/'),
                        "vh.access.adas.port=0",
                        "vh.access.adas.auto-fetch=false",
                        // 这里没有走 0x9208 下发，直接上传：要显式允许收没有下发记录的附件
                        "vh.access.adas.accept-unrequested=true")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    List<HubEvent> events = new CopyOnWriteArrayList<>();
                    context.getBean(EventBus.class).subscribe(EventBus.Spec.of("e2e-attachment"), events::add);
                    byte[] video = "mp4-bytes-of-the-alarm-video".repeat(100).getBytes();
                    AttachmentTerminal t = new AttachmentTerminal(context.getBean(AttachmentAccessServer.class).port(),
                            AlarmKeys.newAlarmNo(), video);

                    // 第一次：存储失败 → 0x9212「补传」，范围是整个文件；不发附件事件
                    store.failNext();
                    t.upload();
                    AttachmentBodies.UploadResult resend = t.awaitResult();
                    assertThat(resend.result).isEqualTo(AttachmentBodies.UploadResult.RESEND);
                    assertThat(resend.missing).singleElement().satisfies(r -> {
                        assertThat(r.offset).isZero();
                        assertThat(r.length).isEqualTo(video.length);
                    });
                    assertThat(events).noneMatch(AttachmentReceived.class::isInstance);

                    // 终端整个重传；存储卡住期间不回「完成」
                    CountDownLatch gate = store.hold();
                    t.upload();
                    assertThat(t.pollResult(Duration.ofMillis(500))).as("存好之前不能回完成").isNull();
                    gate.countDown();
                    AttachmentBodies.UploadResult complete = t.awaitResult();
                    assertThat(complete.result).isEqualTo(AttachmentBodies.UploadResult.COMPLETE);

                    AttachmentReceived received = await(events, AttachmentReceived.class, e -> true);
                    assertThat(received.device().terminalId()).as("没有下发记录时用附件里的终端 ID").isEqualTo("T000001");
                    assertThat(received.size()).isEqualTo(video.length);
                    try (InputStream in = store.open(received.fileKey()).orElseThrow()) {
                        assertThat(in.readAllBytes()).isEqualTo(video);
                    }
                    assertThat(store.attempts.get()).isEqualTo(2);
                    t.close();
                });
    }

    /**
     * 附件端口不鉴权：默认不收平台没下发过 0x9208 的附件，不落盘、不发事件，回「补传」。
     */
    @Test
    void unrequestedAttachmentIsRejectedByDefault() throws Exception {
        FlakyFileStore store = new FlakyFileStore(new LocalFileStore(dataDir.resolve("files-unrequested"), ZONE));
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(CoreAutoConfiguration.class, AccessAutoConfiguration.class))
                .withUserConfiguration(AccessConfiguration.class, AdasAccessConfiguration.class)
                .withBean(FileStore.class, () -> store)
                .withPropertyValues(
                        "vh.data-dir=" + dataDir.toString().replace('\\', '/'),
                        "vh.access.adas.port=0",
                        "vh.access.adas.auto-fetch=false")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    List<HubEvent> events = new CopyOnWriteArrayList<>();
                    context.getBean(EventBus.class).subscribe(EventBus.Spec.of("e2e-unrequested"), events::add);
                    AttachmentTerminal t = new AttachmentTerminal(context.getBean(AttachmentAccessServer.class).port(),
                            AlarmKeys.newAlarmNo(), "forged".repeat(50).getBytes());
                    t.upload();
                    assertThat(t.awaitResult().result).isEqualTo(AttachmentBodies.UploadResult.RESEND);
                    assertThat(store.attempts.get()).as("伪造的附件不能写存储").isZero();
                    assertThat(events).noneMatch(AttachmentReceived.class::isInstance);
                    t.close();
                });
    }

    private void jt808Flow(CommandGateway gateway, SessionRegistry sessions, RawMessageLog rawLog, FileStore files,
                           List<HubEvent> events, int port, int adasPort) throws Exception {
        Terminal t = new Terminal(port);

        // 注册、鉴权
        RegisterResponse registered = t.request(MessageId.REGISTER, new Register().setProvince(44).setCity(300)
                .setMakerId("TEST1").setModel("M1").setTerminalId("T000001").setPlateColor(2).setPlate("粤B12345"),
                MessageId.REGISTER_RESPONSE).getBody();
        assertThat(registered.getResult()).isEqualTo(RegisterResponse.SUCCESS);
        GeneralResponse authed = t.request(MessageId.AUTH, new Auth(registered.getAuthCode()),
                MessageId.PLATFORM_GENERAL_RESPONSE).getBody();
        assertThat(authed.isSuccess()).isTrue();

        DeviceConnected online = await(events, DeviceConnected.class, e -> true);
        assertThat(online.device().terminalId()).isEqualTo(TERMINAL);
        assertThat(online.session().protocol()).isEqualTo(Protocol.JT808);
        assertThat(online.session().protocolVersion()).isEqualTo("2013");
        assertThat(sessions.isOnline(TERMINAL)).isTrue();

        // 位置 + ADAS 报警（带 1 个附件）
        AlarmMark mark = new AlarmMark("T000001", BEIJING, 0, 1);
        AdasAlarm adas = new AdasAlarm().front(40, 10).base(1, SafetyAlarm.FLAG_START, AdasAlarm.FORWARD_COLLISION, 1,
                50, 22.5, 114.0, BEIJING, mark);
        GeneralResponse located = t.request(MessageId.LOCATION, new Location().setLatitude(22.5).setLongitude(114.0)
                .setSpeed(50).setTime(BEIJING).setStatus(0b10).putExtra(Location.EXTRA_MILEAGE, 8888L)
                .putExtra(ActiveSafetyExtension.EXTRA_ADAS, adas), MessageId.PLATFORM_GENERAL_RESPONSE).getBody();
        assertThat(located.isSuccess()).isTrue();

        LocationReported location = await(events, LocationReported.class, e -> !e.replay());
        assertThat(location.position().mileage()).isEqualTo(888.8);
        assertThat(location.position().located()).isTrue();
        assertThat(await(events, SafetyAlarmReported.class, e -> true).alarm().attachmentCount()).isEqualTo(1);
        assertThat(await(events, RawFrameReceived.class, e -> e.messageId() == MessageId.LOCATION).frame())
                .startsWith((byte) 0x7E).endsWith((byte) 0x7E);

        // 自动下发 0x9208，终端按指令把附件传到附件服务
        Jt808Message uploadCommand = t.await(ActiveSafetyExtension.UPLOAD_COMMAND);
        AttachmentBodies.UploadCommand cmd = uploadCommand.getBody();
        assertThat(cmd.host).isEqualTo("127.0.0.1");
        assertThat(cmd.tcpPort).isEqualTo(adasPort);
        t.reply(uploadCommand);
        byte[] picture = "jpeg-bytes-of-the-alarm".getBytes();
        uploadAttachment(adasPort, cmd, picture);
        AttachmentReceived attachment = await(events, AttachmentReceived.class, e -> true);
        assertThat(attachment.device().terminalId()).isEqualTo(TERMINAL);
        assertThat(attachment.alarmNo()).isEqualTo(cmd.alarmNo);
        assertThat(attachment.size()).isEqualTo(picture.length);
        try (InputStream in = files.open(attachment.fileKey()).orElseThrow()) {
            assertThat(in.readAllBytes()).isEqualTo(picture);
        }

        // 文本下发 → 终端通用应答
        CompletableFuture<CommandReply> text = gateway.send(TERMINAL, DeviceCommand.SendText.ttsAndDisplay("前方减速"));
        Jt808Message textMessage = t.await(MessageId.TEXT_MESSAGE);
        assertThat(textMessage.<TextMessage>getBody().getText()).isEqualTo("前方减速");
        t.reply(textMessage);
        CommandReply textReply = text.get(WAIT.toSeconds(), TimeUnit.SECONDS);
        assertThat(textReply.status()).isEqualTo(CommandReply.Status.SUCCESS);
        assertThat(textReply.requestMessageId()).isEqualTo(MessageId.TEXT_MESSAGE);
        assertThat(await(events, CommandReplied.class, e -> e.reply().requestMessageId() == MessageId.TEXT_MESSAGE)
                .device().terminalId()).isEqualTo(TERMINAL);

        // 位置查询 → 0x0201：应答里是位置，同时进总线
        CompletableFuture<CommandReply> query = gateway.send(TERMINAL, new DeviceCommand.QueryLocation());
        Jt808Message queryMessage = t.await(MessageId.LOCATION_QUERY);
        t.send(MessageId.LOCATION_QUERY_RESPONSE, new LocationQueryResponse(queryMessage.getHeader().getSerialNo(),
                new Location().setLatitude(23.1).setLongitude(113.3).setTime(BEIJING)));
        assertThat(query.get(WAIT.toSeconds(), TimeUnit.SECONDS).body())
                .isInstanceOfSatisfying(Position.class, p -> assertThat(p.lat()).isEqualTo(23.1));
        assertThat(await(events, LocationReported.class, e -> e.position().lat() == 23.1)).isNotNull();

        queryRecordingsFlow(gateway, t);

        // 超时、离线按约定以 BizException 失败
        CompletableFuture<CommandReply> silent = gateway.send(TERMINAL, new DeviceCommand.QueryAttributes(),
                Duration.ofMillis(300));
        assertBizError(silent, CommonError.COMMAND_TIMEOUT);
        assertBizError(gateway.send("13900000000", new DeviceCommand.QueryLocation()), CommonError.DEVICE_OFFLINE);

        // 原始报文：上下行都有
        List<RawMessageLog.RawMessage> raw = rawLog.recent(TERMINAL, 100);
        assertThat(raw).anySatisfy(m -> {
            assertThat(m.direction()).isEqualTo(RawMessageLog.Direction.UP);
            assertThat(m.messageId()).isEqualTo(MessageId.REGISTER);
        });
        assertThat(raw).anySatisfy(m -> {
            assertThat(m.direction()).isEqualTo(RawMessageLog.Direction.DOWN);
            assertThat(m.messageId()).isEqualTo(MessageId.TEXT_MESSAGE);
            assertThat(m.hex()).startsWith("7E8300");
        });

        // 平台主动断开
        assertThat(sessions.disconnect(TERMINAL, "测试断开")).isTrue();
        DeviceDisconnected offline = await(events, DeviceDisconnected.class, e -> true);
        assertThat(offline.reason()).isEqualTo("测试断开");
        assertThat(t.channel.closeFuture().await(WAIT.toMillis())).isTrue();
        assertThat(sessions.isOnline(TERMINAL)).isFalse();
    }

    /** 0x9205 的几种应答方式：直接回列表、先回「成功」再回列表、回「失败」、只回「成功」。 */
    private void queryRecordingsFlow(CommandGateway gateway, Terminal t) throws Exception {
        var command = new DeviceCommand.QueryRecordings(0, "261204090000", "261204100000", 0, 0, 0, 0);
        var list = List.of(new Jt1078Bodies.Resource(1, BEIJING, BEIJING.plusMinutes(5), 0, 0, 1, 1, 1024));

        CompletableFuture<CommandReply> direct = gateway.send(TERMINAL, command);
        Jt808Message q1 = t.await(Jt1078Bodies.RESOURCE_QUERY);
        t.send(Jt1078Bodies.RESOURCE_LIST, new Jt1078Bodies.ResourceList(q1.getHeader().getSerialNo(), list));
        assertThat(direct.get(WAIT.toSeconds(), TimeUnit.SECONDS).body()).asInstanceOf(LIST).hasSize(1);

        // 列表里有一项结束时间是乱码：跳过它，其余的照常返回，不能整条丢掉等到超时
        CompletableFuture<CommandReply> dirty = gateway.send(TERMINAL, command);
        int dirtySerial = t.await(Jt1078Bodies.RESOURCE_QUERY).getHeader().getSerialNo();
        t.send(Jt1078Bodies.RESOURCE_LIST, (Jt808Body) (out, header) -> {
            out.writeShort(dirtySerial).writeInt(2);
            String tail = "0000000000000000" + "000101" + "00100000";
            out.writeBytes(ByteBufUtil.decodeHexDump("05" + "261127140551" + "6B0522183635" + tail));
            out.writeBytes(ByteBufUtil.decodeHexDump("01" + "261204090000" + "261204091500" + tail));
        });
        assertThat(dirty.get(WAIT.toSeconds(), TimeUnit.SECONDS).body()).asInstanceOf(LIST).hasSize(1);

        // 先「成功」、紧接着列表：结果是列表，不能是空的
        CompletableFuture<CommandReply> acked = gateway.send(TERMINAL, command);
        Jt808Message q2 = t.await(Jt1078Bodies.RESOURCE_QUERY);
        t.reply(q2);
        t.send(Jt1078Bodies.RESOURCE_LIST, new Jt1078Bodies.ResourceList(q2.getHeader().getSerialNo(), list));
        CommandReply ackedReply = acked.get(WAIT.toSeconds(), TimeUnit.SECONDS);
        assertThat(ackedReply.replyMessageId()).isEqualTo(Jt1078Bodies.RESOURCE_LIST);
        assertThat(ackedReply.body()).asInstanceOf(LIST).hasSize(1);

        // 「成功」之后隔一会儿才上传列表
        CompletableFuture<CommandReply> slow = gateway.send(TERMINAL, command);
        Jt808Message q3 = t.await(Jt1078Bodies.RESOURCE_QUERY);
        t.reply(q3);
        Thread.sleep(300);
        assertThat(slow).isNotDone();
        t.send(Jt1078Bodies.RESOURCE_LIST, new Jt1078Bodies.ResourceList(q3.getHeader().getSerialNo(), list));
        assertThat(slow.get(WAIT.toSeconds(), TimeUnit.SECONDS).body()).asInstanceOf(LIST).hasSize(1);

        // 「失败」不再等列表
        CompletableFuture<CommandReply> refused = gateway.send(TERMINAL, command);
        Jt808Message q4 = t.await(Jt1078Bodies.RESOURCE_QUERY);
        t.send(MessageId.TERMINAL_GENERAL_RESPONSE,
                new GeneralResponse(q4.getHeader().getSerialNo(), q4.getMsgId(), GeneralResponse.FAILURE));
        assertThat(refused.get(WAIT.toSeconds(), TimeUnit.SECONDS).status()).isEqualTo(CommandReply.Status.FAILURE);

        // 只回「成功」：总时长不超过指令超时，提示和完全没应答的不一样
        CompletableFuture<CommandReply> ackOnly = gateway.send(TERMINAL, command, Duration.ofMillis(800));
        t.reply(t.await(Jt1078Bodies.RESOURCE_QUERY));
        assertBizError(ackOnly, CommonError.COMMAND_TIMEOUT);
        assertThatThrownBy(ackOnly::join).hasMessageContaining("已确认收到指令，但没有上传结果");
    }

    private void gb32960Flow(List<HubEvent> events, int port) throws Exception {
        BlockingQueue<GbFrame> inbox = new LinkedBlockingQueue<>();
        Channel ch = connect(port, pipeline -> pipeline
                .addLast(new GbFrameDecoder())
                .addLast(new GbFrameEncoder())
                .addLast(new SimpleChannelInboundHandler<GbFrame>() {
                    @Override
                    protected void channelRead0(ChannelHandlerContext ctx, GbFrame msg) {
                        inbox.add(msg);
                    }
                }));

        ch.writeAndFlush(new GbFrame(Gb32960.LOGIN, GbFrame.CMD, VIN, GbFrame.PLAIN,
                Gb32960.Login.encode(BEIJING, 1, "89860000000000000001")));
        GbFrame loginReply = inbox.poll(WAIT.toSeconds(), TimeUnit.SECONDS);
        assertThat(loginReply).isNotNull();
        assertThat(loginReply.command).isEqualTo(Gb32960.LOGIN);
        assertThat(loginReply.response).isEqualTo(GbFrame.OK);
        DeviceConnected online = await(events, DeviceConnected.class, e -> e.session().protocol() == Protocol.GB32960);
        assertThat(online.device().terminalId()).isEqualTo(VIN);

        Gb32960.Realtime r = new Gb32960.Realtime();
        r.time = BEIJING;
        r.vehicleStatus = 1;
        r.speed = 45.5;
        r.mileage = 1234.5;
        r.voltage = 380;
        r.soc = 80;
        r.located = true;
        r.lng = 114.05;
        r.lat = 22.54;
        r.maxCellVoltage = 3.4;
        r.minCellVoltage = 3.2;
        r.cellVoltages.addAll(List.of(3.3, 3.31));
        r.probeTemps.addAll(List.of(25, 26));
        ch.writeAndFlush(new GbFrame(Gb32960.REALTIME, GbFrame.CMD, VIN, GbFrame.PLAIN, r.encode()));

        EnergyReported energy = await(events, EnergyReported.class, e -> e.command() == Gb32960.REALTIME);
        assertThat(energy.vin()).isEqualTo(VIN);
        assertThat(energy.protocol()).isEqualTo(Protocol.GB32960);
        assertThat(energy.collectedAt()).isEqualTo(BEIJING.atZone(java.time.ZoneId.of("Asia/Shanghai")).toInstant());
        assertThat(energy.data().get("vehicle")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
                .containsEntry("soc", 80).containsEntry("speed", 45.5);
        LocationReported location = await(events, LocationReported.class, e -> e.device().terminalId().equals(VIN));
        assertThat(location.position().lat()).isEqualTo(22.54);
        assertThat(location.position().mileage()).isEqualTo(1234.5);
        ch.close().sync();
    }

    private void hj1322Flow(List<HubEvent> events, int port) throws Exception {
        String mein = "MEIN0000000000001";
        BlockingQueue<GbFrame> inbox = new LinkedBlockingQueue<>();
        Channel ch = connect(port, pipeline -> pipeline
                .addLast(new GbFrameDecoder(GbFrame.Header.GB17691))
                .addLast(new GbFrameEncoder())
                .addLast(new SimpleChannelInboundHandler<GbFrame>() {
                    @Override
                    protected void channelRead0(ChannelHandlerContext ctx, GbFrame msg) {
                        inbox.add(msg);
                    }
                }));

        ch.writeAndFlush(GbFrame.gb17691(Hj1322.LOGIN, mein, 1, GbFrame.PLAIN,
                Hj1322.Login.encode(BEIJING, 1, "89860000000000000001")));
        DeviceConnected online = await(events, DeviceConnected.class, e -> e.session().protocol() == Protocol.HJ1322);
        assertThat(online.device().terminalId()).isEqualTo(mein);

        Hj1322.Realtime r = new Hj1322.Realtime();
        r.time = BEIJING;
        r.flow = 1;
        r.position = Hj1322.Position.of(114.05, 22.54);
        r.stream = new Hj1322.Stream();
        r.stream.speed = 6.0;
        r.stream.noxDown = 45.5;
        r.stats = new Hj1322.Stats();
        r.stats.avgPower = 85.3;
        r.signR = new byte[32];
        r.signS = new byte[32];
        ch.writeAndFlush(GbFrame.gb17691(Hj1322.REALTIME, mein, 1, GbFrame.PLAIN, r.encode()));

        EnergyReported energy = await(events, EnergyReported.class, e -> e.command() == Hj1322.REALTIME);
        assertThat(energy.vin()).isEqualTo(mein);
        assertThat(energy.protocol()).isEqualTo(Protocol.HJ1322);
        assertThat(energy.data()).containsEntry("signed", true);
        assertThat(energy.data().get("stats")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
                .containsEntry("avgPower", 85.3);
        LocationReported location = await(events, LocationReported.class, e -> e.device().terminalId().equals(mein));
        assertThat(location.position().lng()).isEqualTo(114.05);
        assertThat(inbox).as("HJ 1322 平台不应答").isEmpty();
        ch.close().sync();
    }

    /** 扮演终端连上附件服务，按 0x1210 → 0x1211 → 文件数据 → 0x1212 传一个文件。 */
    private void uploadAttachment(int port, AttachmentBodies.UploadCommand cmd, byte[] data) throws Exception {
        String name = ActiveSafetyExtension.fileName(AttachmentBodies.FILE_IMAGE, new AdasAlarm(), 0, cmd.alarmNo, "jpg");
        BlockingQueue<Jt808Message> inbox = new LinkedBlockingQueue<>();
        Channel ch = connect(port, pipeline -> {
            // 文件数据帧不是 808 帧，编码器放在 808 帧编码器之前（靠近流水线头部），不被转义
            pipeline.addLast(new FileChunkEncoder());
            Jt808Codecs.addTo(pipeline);
            pipeline.addLast(collector(inbox));
        });
        Jt808Header header = Jt808Header.of(Jt808Version.V2013, TERMINAL, 0, 0);
        ch.writeAndFlush(new Jt808Message(Jt808Header.to(header, ActiveSafetyExtension.ALARM_ATTACHMENT_INFO, 0),
                new AttachmentBodies.AlarmAttachmentInfo("T000001", cmd.mark, cmd.alarmNo, 0,
                        List.of(new AttachmentBodies.FileItem(name, data.length)))));
        assertThat(poll(inbox, MessageId.PLATFORM_GENERAL_RESPONSE).<GeneralResponse>getBody().isSuccess()).isTrue();
        AttachmentBodies.FileInfo info = new AttachmentBodies.FileInfo(name, AttachmentBodies.FILE_IMAGE, data.length);
        ch.writeAndFlush(new Jt808Message(Jt808Header.to(header, ActiveSafetyExtension.FILE_INFO, 1), info));
        assertThat(poll(inbox, MessageId.PLATFORM_GENERAL_RESPONSE).<GeneralResponse>getBody().isSuccess()).isTrue();
        ch.writeAndFlush(new AttachmentBodies.FileChunk(name, 0, data));
        ch.writeAndFlush(new Jt808Message(Jt808Header.to(header, ActiveSafetyExtension.FILE_UPLOAD_COMPLETE, 2), info));
        AttachmentBodies.UploadResult result = poll(inbox, ActiveSafetyExtension.FILE_UPLOAD_RESULT).getBody();
        assertThat(result.result).isEqualTo(AttachmentBodies.UploadResult.COMPLETE);
        ch.close().sync();
    }

    // ---------------- 工具 ----------------

    /** 一台用协议库编解码器扮演的 808 终端。 */
    private final class Terminal {
        final Channel channel;
        final BlockingQueue<Jt808Message> inbox = new LinkedBlockingQueue<>();
        int serial;

        Terminal(int port) throws InterruptedException {
            channel = connect(port, pipeline -> {
                Jt808Codecs.addTo(pipeline);
                pipeline.addLast(collector(inbox));
            });
        }

        void send(int msgId, Object body) {
            channel.writeAndFlush(new Jt808Message(Jt808Header.of(Jt808Version.V2013, TERMINAL, msgId, serial++), body));
        }

        Jt808Message request(int msgId, Object body, int replyId) throws InterruptedException {
            send(msgId, body);
            return await(replyId);
        }

        Jt808Message await(int msgId) throws InterruptedException {
            return poll(inbox, msgId);
        }

        /** 对平台下发的指令回终端通用应答（成功）。 */
        void reply(Jt808Message command) {
            send(MessageId.TERMINAL_GENERAL_RESPONSE,
                    new GeneralResponse(command.getHeader().getSerialNo(), command.getMsgId(), GeneralResponse.SUCCESS));
        }
    }

    private static Channel connect(int port, Consumer<io.netty.channel.ChannelPipeline> init) throws InterruptedException {
        return new Bootstrap().group(clientGroup).channel(NioSocketChannel.class)
                .handler(new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel ch) {
                        init.accept(ch.pipeline());
                    }
                })
                .connect("127.0.0.1", port).sync().channel();
    }

    private static ChannelHandler collector(BlockingQueue<Jt808Message> inbox) {
        return new SimpleChannelInboundHandler<Jt808Message>() {
            @Override
            protected void channelRead0(ChannelHandlerContext ctx, Jt808Message msg) {
                inbox.add(msg);
            }
        };
    }

    private static Jt808Message poll(BlockingQueue<Jt808Message> inbox, int msgId) throws InterruptedException {
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (System.nanoTime() < deadline) {
            Jt808Message m = inbox.poll(100, TimeUnit.MILLISECONDS);
            if (m != null && m.getMsgId() == msgId) {
                return m;
            }
        }
        throw new AssertionError("等待 0x%04X 超时".formatted(msgId));
    }

    /** 在已收到的全部事件里找（总线是异步投递的，事件之间的先后不作假设）。 */
    private static <T extends HubEvent> T await(List<HubEvent> events, Class<T> type, Predicate<T> filter)
            throws InterruptedException {
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (System.nanoTime() < deadline) {
            for (HubEvent e : events) {
                if (type.isInstance(e) && filter.test(type.cast(e))) {
                    return type.cast(e);
                }
            }
            Thread.sleep(20);
        }
        throw new AssertionError("等待事件 " + type.getSimpleName() + " 超时，已收到：" + events);
    }

    private static void assertBizError(CompletableFuture<?> future, CommonError expected) {
        assertThatThrownBy(() -> future.get(WAIT.toSeconds(), TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .cause().isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getError()).isEqualTo(expected));
    }
    /** 扮演终端连上附件服务：先报 0x1210、0x1211，之后可以反复「传数据 + 0x1212」。 */
    private final class AttachmentTerminal {
        final Channel channel;
        final BlockingQueue<Jt808Message> inbox = new LinkedBlockingQueue<>();
        final Jt808Header header = Jt808Header.of(Jt808Version.V2013, TERMINAL, 0, 0);
        final AttachmentBodies.FileInfo info;
        final byte[] data;
        int serial;

        AttachmentTerminal(int port, String alarmNo, byte[] data) throws InterruptedException {
            this.data = data;
            this.channel = connect(port, pipeline -> {
                pipeline.addLast(new FileChunkEncoder());
                Jt808Codecs.addTo(pipeline);
                pipeline.addLast(collector(inbox));
            });
            AlarmMark mark = new AlarmMark("T000001", BEIJING, 0, 1);
            String name = ActiveSafetyExtension.fileName(AttachmentBodies.FILE_VIDEO, new AdasAlarm(), 0, alarmNo, "mp4");
            this.info = new AttachmentBodies.FileInfo(name, AttachmentBodies.FILE_VIDEO, data.length);
            send(ActiveSafetyExtension.ALARM_ATTACHMENT_INFO, new AttachmentBodies.AlarmAttachmentInfo("T000001", mark,
                    alarmNo, 0, List.of(new AttachmentBodies.FileItem(name, data.length))));
            assertThat(poll(inbox, MessageId.PLATFORM_GENERAL_RESPONSE).<GeneralResponse>getBody().isSuccess()).isTrue();
            send(ActiveSafetyExtension.FILE_INFO, info);
            assertThat(poll(inbox, MessageId.PLATFORM_GENERAL_RESPONSE).<GeneralResponse>getBody().isSuccess()).isTrue();
        }

        /** 分两块传完整个文件，再报 0x1212 上传完成。 */
        void upload() {
            int half = data.length / 2;
            channel.write(new AttachmentBodies.FileChunk(info.name, 0, Arrays.copyOfRange(data, 0, half)));
            channel.write(new AttachmentBodies.FileChunk(info.name, half, Arrays.copyOfRange(data, half, data.length)));
            send(ActiveSafetyExtension.FILE_UPLOAD_COMPLETE, info);
        }

        AttachmentBodies.UploadResult awaitResult() throws InterruptedException {
            return poll(inbox, ActiveSafetyExtension.FILE_UPLOAD_RESULT).getBody();
        }

        AttachmentBodies.UploadResult pollResult(Duration wait) throws InterruptedException {
            Jt808Message m = inbox.poll(wait.toMillis(), TimeUnit.MILLISECONDS);
            return m != null && m.getMsgId() == ActiveSafetyExtension.FILE_UPLOAD_RESULT ? m.getBody() : null;
        }

        void send(int msgId, Object body) {
            channel.writeAndFlush(new Jt808Message(Jt808Header.to(header, msgId, serial++), body));
        }

        void close() throws InterruptedException {
            channel.close().sync();
        }
    }

    /** 可以让下一次写入失败、或者卡住直到放行的文件存储。 */
    private static final class FlakyFileStore implements FileStore {
        final FileStore delegate;
        final AtomicInteger attempts = new AtomicInteger();
        final AtomicBoolean failNext = new AtomicBoolean();
        volatile CountDownLatch gate;

        FlakyFileStore(FileStore delegate) {
            this.delegate = delegate;
        }

        void failNext() {
            failNext.set(true);
        }

        CountDownLatch hold() {
            CountDownLatch latch = new CountDownLatch(1);
            gate = latch;
            return latch;
        }

        @Override
        public String put(String category, String fileName, InputStream content, long size) throws IOException {
            attempts.incrementAndGet();
            CountDownLatch latch = gate;
            if (latch != null) {
                try {
                    if (!latch.await(WAIT.toMillis(), TimeUnit.MILLISECONDS)) {
                        throw new IOException("测试没有放行");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(e);
                }
            }
            if (failNext.getAndSet(false)) {
                throw new IOException("模拟存储故障");
            }
            return delegate.put(category, fileName, content, size);
        }

        @Override
        public Optional<InputStream> open(String key) throws IOException {
            return delegate.open(key);
        }

        @Override
        public Optional<Long> size(String key) throws IOException {
            return delegate.size(key);
        }

        @Override
        public boolean delete(String key) throws IOException {
            return delegate.delete(key);
        }
    }
}

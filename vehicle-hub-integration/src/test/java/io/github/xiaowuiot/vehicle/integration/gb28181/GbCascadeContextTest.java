package io.github.xiaowuiot.vehicle.integration.gb28181;

import io.github.xiaowuiot.protocol.gb28181.manscdp.Catalog;
import io.github.xiaowuiot.protocol.gb28181.manscdp.CatalogItem;
import io.github.xiaowuiot.protocol.gb28181.manscdp.MobilePosition;
import io.github.xiaowuiot.protocol.gb28181.sdp.MediaTransport;
import io.github.xiaowuiot.protocol.gb28181.server.Credential;
import io.github.xiaowuiot.protocol.gb28181.server.Gb28181Exception;
import io.github.xiaowuiot.protocol.gb28181.server.Gb28181Listener;
import io.github.xiaowuiot.protocol.gb28181.server.Gb28181SipServer;
import io.github.xiaowuiot.protocol.gb28181.server.InviteRequest;
import io.github.xiaowuiot.protocol.gb28181.server.InviteSession;
import io.github.xiaowuiot.protocol.gb28181.server.SipDevice;
import io.github.xiaowuiot.vehicle.IntegrationTestApplication;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.core.video.CascadeMedia;
import io.github.xiaowuiot.vehicle.core.video.VideoCatalog;
import io.github.xiaowuiot.vehicle.core.video.VideoChannel;
import io.github.xiaowuiot.vehicle.integration.support.VehicleScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * 国标级联整个跑一遍：后台配置上级 → 注册（摘要认证）→ 上级查目录（组织树、编码稳定）→ 点播（INVITE → 媒体开始推
 * → 200 OK）→ 上级 BYE 停推 → 这边流断了给上级发 BYE → 位置订阅 → 停用注销。上级用平台端 {@link Gb28181SipServer}
 * （也就是第一期接国标设备的那一套）当，媒体用假的。
 */
@SpringBootTest(classes = {IntegrationTestApplication.class, GbCascadeContextTest.Fakes.class},
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
class GbCascadeContextTest {

    static final String UPPER = "34010000002000000001";
    static final String LOCAL = "44030000002000000001";
    static final String PASSWORD = "12345678";
    static final String TERMINAL = "13800138000";

    static Gb28181SipServer upper;
    static final BlockingQueue<String> upperEvents = new LinkedBlockingQueue<>();

    @Autowired
    GbCascadeAdminService admin;
    @Autowired
    GbCascadeService service;
    @Autowired
    GbCascadeCodeRepository codeRepo;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    EventBus bus;
    @Autowired
    FakeMedia media;

    @TestConfiguration
    static class Fakes {
        @Bean
        VideoCatalog testVideoCatalog() {
            return new VideoCatalog() {
                @Override
                public List<Org> orgs() {
                    return List.of(new Org(1, "总公司", null), new Org(7, "渣土车队", 1L), new Org(9, "无车组织", 1L));
                }

                @Override
                public List<VideoVehicle> vehicles() {
                    // 通道号跳号：1 号和 5 号（DVR 把 LAN 口的云台机映射到 5 号）
                    return List.of(new VideoVehicle(100, "粤B12345", 7L, TERMINAL,
                            List.of(new VideoChannel(1, false), new VideoChannel(5, true))));
                }
            };
        }

        @Bean
        FakeMedia testCascadeMedia() {
            return new FakeMedia();
        }
    }

    /** 假的媒体：记下开始 / 停止，立刻给本地端口 */
    static class FakeMedia implements CascadeMedia {
        final List<SendRequest> started = new CopyOnWriteArrayList<>();
        final List<String> stopped = new CopyOnWriteArrayList<>();
        final Map<String, Consumer<String>> onEnded = new ConcurrentHashMap<>();

        @Override
        public CompletableFuture<SendSession> start(SendRequest request, Consumer<String> ended) {
            started.add(request);
            String id = "send-" + started.size();
            onEnded.put(id, ended);
            return CompletableFuture.completedFuture(new SendSession(id, "10.0.0.5", 30000 + started.size()));
        }

        @Override
        public void stop(String sessionId) {
            stopped.add(sessionId);
        }

        @Override
        public List<SendView> sessions() {
            return List.of();
        }
    }

    @BeforeAll
    static void startUpper() throws Exception {
        upper = Gb28181SipServer.builder()
                .serverId(UPPER)
                .host("127.0.0.1")
                .bindAddress("127.0.0.1")
                .port(0)
                .tcp(false)
                .authenticator((id, req, remote) -> CompletableFuture.completedFuture(
                        LOCAL.equals(id) ? Credential.password(PASSWORD, null) : Credential.reject("unknown")))
                .listener(new Gb28181Listener() {
                    @Override
                    public void onRegistered(SipDevice device, boolean first) {
                        upperEvents.add("registered " + device.deviceId() + " " + first);
                    }

                    @Override
                    public void onUnregistered(SipDevice device, String reason) {
                        upperEvents.add("offline " + reason);
                    }

                    @Override
                    public void onMobilePosition(SipDevice device, MobilePosition p) {
                        upperEvents.add("position " + p.deviceId + " " + p.longitude);
                    }

                    @Override
                    public void onBye(SipDevice device, InviteSession session) {
                        upperEvents.add("bye " + session.channelId());
                    }
                })
                .build();
        upper.start();
    }

    @AfterAll
    static void stopUpper() {
        upper.stop();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        registry.add("vh.data-dir", () -> {
            try {
                return Files.createTempDirectory("vh-gbcascade-it").toString();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
        registry.add("spring.datasource.url", () -> "jdbc:h2:mem:gbcascade;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
        registry.add("spring.jpa.properties.hibernate.jdbc.time_zone", () -> "UTC");
        registry.add("vh.integration.outbound.allow-loopback", () -> "true");
        registry.add("vh.integration.gb28181-cascade.port", () -> "0");
        registry.add("vh.integration.gb28181-cascade.host", () -> "127.0.0.1");
        registry.add("vh.integration.gb28181-cascade.bind-address", () -> "127.0.0.1");
        registry.add("vh.integration.gb28181-cascade.min-position-interval", () -> "1");
    }

    private static GbCascadeAdminService.UpstreamForm form(String name, boolean enabled) {
        return new GbCascadeAdminService.UpstreamForm(name, UPPER, null, "127.0.0.1", upper.getPort(), "UDP", LOCAL,
                PASSWORD, 3600, 5, 3, VehicleScope.all(false), "TREE", null, null, null, null, 4, "测试车辆", true,
                enabled, null);
    }

    @Test
    void cascadeEndToEnd() throws Exception {
        var view = admin.create(form("市局视频平台", true));
        assertThat(view.password()).isEqualTo("******");
        assertThat(next(upperEvents, "registered")).isEqualTo("registered " + LOCAL + " true");
        await().atMost(Duration.ofSeconds(5)).until(() -> "REGISTERED".equals(admin.get(view.id()).runtime().state()));

        // ---------- 目录：根 215、组织 216（含上级组织，不含没车的组织）、车辆 216、两个通道 131 ----------
        Catalog catalog = upper.queryCatalog(LOCAL).get(10, TimeUnit.SECONDS);
        List<String> ids = catalog.items.stream().map(i -> i.deviceId).toList();
        assertThat(catalog.sumNum).isEqualTo(6);
        assertThat(ids).hasSize(6);
        CatalogItem root = item(catalog, "4403000000" + "215" + "0" + "000001");
        assertThat(root.name).isEqualTo("测试车辆");
        List<CatalogItem> channels = catalog.items.stream().filter(i -> "131".equals(i.typeCode())).toList();
        assertThat(channels).hasSize(2);
        assertThat(channels.get(0).name).isEqualTo("粤B12345 通道1");
        assertThat(channels.get(0).ptzType).isEqualTo(3);
        assertThat(channels.get(1).name).isEqualTo("粤B12345 通道5");
        CatalogItem vehicle = item(catalog, channels.get(0).parentId);
        assertThat(vehicle.name).isEqualTo("粤B12345");
        CatalogItem fleet = item(catalog, vehicle.parentId);
        assertThat(fleet.name).isEqualTo("渣土车队");
        assertThat(item(catalog, fleet.parentId).name).isEqualTo("总公司");
        assertThat(catalog.items.stream().noneMatch(i -> "无车组织".equals(i.name))).isTrue();

        // 编码稳定：再查一次、换一个新的分配器（相当于重启）都一样
        Catalog again = upper.queryCatalog(LOCAL).get(10, TimeUnit.SECONDS);
        assertThat(again.items.stream().map(i -> i.deviceId).toList()).containsExactlyInAnyOrderElementsOf(ids);
        GbCascadeCodes restarted = new GbCascadeCodes(codeRepo, tx);
        int serial = restarted.find(GbCascadeCodes.Kind.CHANNEL, GbCascadeCodes.channelRef(100, 1)).orElseThrow();
        assertThat(channels.get(0).deviceId).isEqualTo(GbCascadeCodes.code("4403000000", "131", serial));
        assertThat(admin.preview(view.id(), 100).channels()).isEqualTo(2);

        // ---------- 点播：INVITE → 媒体开始推 → 200 OK（SDP 是媒体给的地址）→ 上级 BYE → 停推 ----------
        String ch1 = channels.get(0).deviceId;
        InviteSession s = upper.invite(LOCAL, ch1, new InviteRequest("10.0.0.9", 20000, "0100000001",
                MediaTransport.UDP)).get(10, TimeUnit.SECONDS);
        assertThat(s.answer().connectionAddress()).isEqualTo("10.0.0.5");
        assertThat(s.answer().mediaPort()).isEqualTo(30001);
        CascadeMedia.SendRequest req = media.started.getFirst();
        assertThat(req.terminalId()).isEqualTo(TERMINAL);
        assertThat(req.channel()).isEqualTo(1);
        assertThat(req.subStream()).isTrue();
        assertThat(req.dstIp()).isEqualTo("10.0.0.9");
        assertThat(req.dstPort()).isEqualTo(20000);
        assertThat(req.ssrc()).isEqualTo("0100000001");
        assertThat(req.transport()).isEqualTo(CascadeMedia.Transport.UDP);
        assertThat(service.plays(view.id())).hasSize(1);
        upper.bye(s.callId()).get(5, TimeUnit.SECONDS);
        await().atMost(Duration.ofSeconds(5)).until(() -> media.stopped.contains("send-1"));
        await().atMost(Duration.ofSeconds(5)).until(() -> service.plays(view.id()).isEmpty());

        // 上级 TCP 被动收流 → 这边主动连过去
        InviteSession tcp = upper.invite(LOCAL, channels.get(1).deviceId, new InviteRequest("10.0.0.9", 20002,
                "0100000002", MediaTransport.TCP_PASSIVE)).get(10, TimeUnit.SECONDS);
        assertThat(media.started.get(1).transport()).isEqualTo(CascadeMedia.Transport.TCP_CONNECT);
        assertThat(media.started.get(1).channel()).isEqualTo(5);
        assertThat(tcp.answer().transport()).isEqualTo(MediaTransport.TCP_ACTIVE);
        // 这边的流断了（终端掉线）：给上级发 BYE
        media.onEnded.get("send-2").accept("视频流已关闭");
        assertThat(next(upperEvents, "bye")).isEqualTo("bye " + channels.get(1).deviceId);
        await().atMost(Duration.ofSeconds(5)).until(() -> media.stopped.contains("send-2"));

        // 不存在的通道 404
        ExecutionException e = org.junit.jupiter.api.Assertions.assertThrows(ExecutionException.class,
                () -> upper.invite(LOCAL, "44030000001310999999", new InviteRequest("10.0.0.9", 20000,
                        "0100000003", MediaTransport.UDP)).get(10, TimeUnit.SECONDS));
        assertThat(((Gb28181Exception) e.getCause()).status()).isEqualTo(404);

        // ---------- 位置订阅：808 位置按通道编码发给上级 ----------
        DeviceRef car = new DeviceRef(TERMINAL, 1L, 100L, "粤B12345", 2, null, 7L);
        Position p = Position.builder().lng(114.05).lat(22.54).speed(40).direction(90).gpsTime(Instant.now())
                .statusFlags(3).build();
        bus.publish(new HubEvent.LocationReported(car, p, false, Instant.now()));
        await().atMost(Duration.ofSeconds(5)).until(() -> !service.latest().isEmpty());
        upper.subscribeMobilePosition(LOCAL, 1, 60).get(5, TimeUnit.SECONDS);
        String position = next(upperEvents, "position");
        assertThat(position).startsWith("position 4403000000131").endsWith(" 114.05");

        // ---------- 停用：注销 ----------
        admin.setEnabled(view.id(), false);
        assertThat(next(upperEvents, "offline")).contains("注销");
        assertThat(admin.get(view.id()).runtime().state()).isEqualTo("DISABLED");
        await().atMost(Duration.ofSeconds(5)).until(() -> !service.status().running());

        // 平铺：只有通道，ParentID 是本平台编码；同一辆车的序号和组织树那边一样，前缀按这个上级
        var flat = admin.create(new GbCascadeAdminService.UpstreamForm("区应急平台", UPPER, null, "127.0.0.1", 5060, "UDP",
                LOCAL, PASSWORD, null, null, null, VehicleScope.all(false), "FLAT", "4403050000", null, null, "132",
                null, null, null, false, null));
        var preview = admin.preview(flat.id(), 100);
        assertThat(preview.total()).isEqualTo(2);
        assertThat(preview.items()).allSatisfy(i -> assertThat(i.get("parentId")).isEqualTo(LOCAL));
        assertThat(preview.items().getFirst().get("deviceId"))
                .isEqualTo(GbCascadeCodes.code("4403050000", "132", serial));

        // 配置校验：类型码不能重复
        var bad = new GbCascadeAdminService.UpstreamForm("bad", UPPER, null, "127.0.0.1", 5060, "UDP", LOCAL, PASSWORD,
                null, null, null, VehicleScope.all(false), "TREE", null, "216", "216", "131", null, null, null, false,
                null);
        assertThatThrownBy(() -> admin.create(bad)).hasMessageContaining("类型码");
    }

    private static CatalogItem item(Catalog c, String id) {
        return c.items.stream().filter(i -> i.deviceId.equals(id)).findFirst()
                .orElseThrow(() -> new AssertionError("目录里没有 " + id));
    }

    private static String next(BlockingQueue<String> q, String prefix) throws InterruptedException {
        long until = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < until) {
            String e = q.poll(200, TimeUnit.MILLISECONDS);
            if (e != null && e.startsWith(prefix)) {
                return e;
            }
        }
        throw new AssertionError("等不到事件：" + prefix);
    }
}

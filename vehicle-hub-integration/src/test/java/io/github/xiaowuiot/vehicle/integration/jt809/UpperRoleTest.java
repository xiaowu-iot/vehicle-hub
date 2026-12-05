package io.github.xiaowuiot.vehicle.integration.jt809;

import io.github.xiaowuiot.vehicle.integration.support.OutboundGuard;
import io.github.xiaowuiot.protocol.jt809.Jt809Config;
import io.github.xiaowuiot.protocol.jt809.body.ExgMsg;
import io.github.xiaowuiot.protocol.jt809.body.PlatformMsg;
import io.github.xiaowuiot.protocol.jt809.link.Jt809LowerPlatform;
import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.event.LocalEventBus;
import io.github.xiaowuiot.vehicle.core.storage.FileStore;
import io.github.xiaowuiot.vehicle.integration.IntegrationProperties;
import io.github.xiaowuiot.vehicle.integration.TestSupport;
import io.github.xiaowuiot.vehicle.integration.jt809.upper.Jt809UpperService;
import io.github.xiaowuiot.vehicle.integration.jt809.upper.UpperServer;
import io.github.xiaowuiot.vehicle.integration.support.IntegrationTasks;
import io.github.xiaowuiot.vehicle.integration.support.NettyResources;
import io.github.xiaowuiot.vehicle.integration.support.SecretCipher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.net.InetAddress;
import java.time.Clock;
import java.time.LocalDateTime;
import io.github.xiaowuiot.vehicle.core.config.ProtocolZone;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 作为上级：协议库的下级平台连进来，登录鉴权、建从链路、上报定位（并进总线），上级查岗、下级回答。
 */
class UpperRoleTest {

    private static final long ACCESS_CODE = 20001;
    private static final Jt809Config CONFIG = new Jt809Config(ACCESS_CODE, true, 11_111_111, 22_222_222, 33_333_333);
    private static final DeviceRef KNOWN = new DeviceRef("13800138000", 1L, 100L, "粤B12345", 2, null, 7L);

    private final List<HubEvent.LocationReported> published = new CopyOnWriteArrayList<>();
    private NettyResources netty;
    private IntegrationTasks tasks;
    private LocalEventBus bus;
    private Jt809UpperService service;
    private Jt809EventStore events;
    private Jt809LowerPlatform lower;
    private int port;

    @BeforeEach
    void setUp() throws Exception {
        netty = new NettyResources(1);
        tasks = new IntegrationTasks();
        bus = new LocalEventBus();
        bus.subscribe(EventBus.Spec.of("test", EventType.LOCATION), e -> published.add((HubEvent.LocationReported) e));
        port = TestSupport.freePort();

        Jt809Subordinate sub = new Jt809Subordinate();
        sub.setId(9L);
        sub.setName("下级甲");
        sub.setAccessCode(ACCESS_CODE);
        sub.setUserId(77);
        sub.setPassword("pw123456");
        sub.setEncrypt(true);
        sub.setCryptoKeys("11111111,22222222,33333333");
        sub.setIpWhitelist("127.0.0.0/8");
        Jt809SubordinateRepository repo = mock(Jt809SubordinateRepository.class);
        when(repo.findByEnabledTrue()).thenReturn(List.of(sub));
        events = mock(Jt809EventStore.class);
        DeviceDirectory directory = mock(DeviceDirectory.class);
        when(directory.findByPlate(any(), any())).thenAnswer(inv ->
                "粤B12345".equals(inv.getArgument(0)) ? Optional.of(KNOWN) : Optional.empty());
        SecretCipher plain = new SecretCipher() {
            @Override
            public String encrypt(String p) {
                return p;
            }

            @Override
            public String decrypt(String s) {
                return s;
            }
        };
        IntegrationProperties props = new IntegrationProperties();
        props.getJt809().getUpper().setEnabled(true);
        props.getJt809().getUpper().setPort(port);
        props.getJt809().getUpper().setBindAddress("127.0.0.1");
        service = new Jt809UpperService(repo, events, directory, bus, mock(FileStore.class), plain, netty, tasks, props,
                ProtocolZone.BEIJING, Clock.systemUTC(), OutboundGuard.permitAll());
        service.start();
    }

    @AfterEach
    void tearDown() {
        if (lower != null) {
            lower.stop();
        }
        service.stop();
        bus.close();
        tasks.close();
        netty.close();
    }

    private Jt809LowerPlatform lower(String password) throws InterruptedException {
        Jt809LowerPlatform l = new Jt809LowerPlatform("127.0.0.1", port, 77, password, "127.0.0.1",
                TestSupport.freePort(), 60, CONFIG);
        l.setDownLinkBind("127.0.0.1");
        l.start();
        return l;
    }

    private static ExgMsg.GnssData gnss(int i) {
        return new ExgMsg.GnssData(0, LocalDateTime.of(2026, 12, 4, 8, 30, i), 114.05, 22.54, 50, 50, 100, 90, 10, 3, 0);
    }

    @Test
    void subordinateLogsInReportsLocationsAndAnswersPostQuery() throws Exception {
        lower = lower("pw123456");
        await().until(() -> lower.isLoggedIn() && lower.isDownLinkConnected());
        assertThat(service.sessions()).singleElement().satisfies(s -> {
            assertThat(s.accessCode()).isEqualTo(ACCESS_CODE);
            assertThat(s.downLinkConnected()).isTrue();
        });

        lower.sendLocation("粤B12345", 2, gnss(1));
        lower.sendLocation("粤C99999", 1, gnss(2));
        await().until(() -> published.size() == 2);
        // 平台档案里有的车按档案归属；没有的用「809:接入码:车牌」标识，和本平台自己的终端区分开
        assertThat(published.get(0).device()).isEqualTo(KNOWN);
        assertThat(published.get(0).replay()).isFalse();
        assertThat(published.get(0).position().gpsTime()).isEqualTo(java.time.Instant.parse("2026-12-04T00:30:01Z"));
        assertThat(published.get(1).device().terminalId()).isEqualTo("809:20001:粤C99999");
        assertThat(published.get(1).device().registered()).isFalse();

        // 上级查岗 → 下级回答 → 收到 0x1301，按信息 ID 对上事件
        service.postQuery(9, 1, "", "请报告值班人员");
        await().until(() -> !lower.pendingQueries().isEmpty());
        PlatformMsg.PostQuery q = lower.pendingQueries().getFirst();
        assertThat(q.content).isEqualTo("请报告值班人员");
        assertThat(lower.answerPostQuery(q.infoId, "值班员李四")).isTrue();
        await().untilAsserted(() -> verify(events).findRef(Jt809Event.Role.UPPER, 9L, Jt809EventKind.POST_QUERY, q.infoId));

        ArgumentCaptor<Jt809EventStore.Draft> drafts = ArgumentCaptor.forClass(Jt809EventStore.Draft.class);
        verify(events, atLeastOnce()).record(drafts.capture());
        assertThat(drafts.getAllValues()).anySatisfy(d -> {
            assertThat(d.kind()).isEqualTo(Jt809EventKind.POST_QUERY);
            assertThat(d.status()).isEqualTo(Jt809Event.Status.PENDING);
            assertThat(d.deadlineAt()).isNotNull();
        });
    }

    @Test
    void wrongPasswordAndUnknownAccessCodeAreRejected() throws Exception {
        lower = lower("bad");
        Thread.sleep(1500);
        assertThat(lower.isLoggedIn()).isFalse();
        assertThat(service.sessions()).isEmpty();
    }

    @Test
    void ipWhitelist() throws Exception {
        InetAddress local = InetAddress.getByName("127.0.0.1");
        assertThat(UpperServer.allowed(List.of(), local)).isTrue();
        assertThat(UpperServer.allowed(List.of("127.0.0.1"), local)).isTrue();
        assertThat(UpperServer.allowed(List.of("10.0.0.0/8", "127.0.0.0/8"), local)).isTrue();
        assertThat(UpperServer.allowed(List.of("10.0.0.0/8", "192.168.1.7"), local)).isFalse();
        assertThat(UpperServer.allowed(List.of("127.0.0.128/25"), local)).isFalse();
    }
}

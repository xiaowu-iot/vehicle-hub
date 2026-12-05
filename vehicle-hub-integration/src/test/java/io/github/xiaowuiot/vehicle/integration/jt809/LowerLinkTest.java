package io.github.xiaowuiot.vehicle.integration.jt809;

import io.github.xiaowuiot.vehicle.integration.support.OutboundGuard;
import io.github.xiaowuiot.protocol.jt809.Jt809Config;
import io.github.xiaowuiot.protocol.jt809.Jt809Message;
import io.github.xiaowuiot.protocol.jt809.body.ExgMsg;
import io.github.xiaowuiot.protocol.jt809.body.PlatformMsg;
import io.github.xiaowuiot.protocol.jt809.body.VehicleBodies;
import io.github.xiaowuiot.protocol.jt809.body.VehicleMsg;
import io.github.xiaowuiot.protocol.jt809.link.Jt809UpperPlatform;
import io.github.xiaowuiot.vehicle.integration.TestSupport;
import io.github.xiaowuiot.vehicle.integration.jt809.lower.LowerLink;
import io.github.xiaowuiot.vehicle.integration.support.NettyResources;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * 809 下级链路对接协议库的模拟上级：登录、主从链路、定位上报、断线缓存补报、查岗往返、督办、数量对账。
 */
class LowerLinkTest {

    private static final Jt809Config CONFIG = new Jt809Config(10001, true, 10_000_000, 20_000_000, 30_000_000);

    private final List<Jt809Message> downlinks = new CopyOnWriteArrayList<>();
    private NettyResources netty;
    private Jt809UpperPlatform upper;
    private LowerLink link;
    private int mainPort;

    @BeforeEach
    void setUp() {
        netty = new NettyResources(1);
        mainPort = TestSupport.freePort();
        upper = new Jt809UpperPlatform(mainPort, 66, "pass1234", CONFIG);
        upper.setBindAddress("127.0.0.1");
        link = new LowerLink(new LowerLink.Settings("测试链路", "127.0.0.1", mainPort, 66, "pass1234", "127.0.0.1",
                TestSupport.freePort(), "127.0.0.1", 10, CONFIG, 1000), netty.group(), downlinks::add, Clock.systemUTC(),
                OutboundGuard.permitAll());
    }

    @AfterEach
    void tearDown() {
        link.stop();
        upper.stop();
        netty.close();
    }

    private static ExgMsg.GnssData gnss(int i) {
        return new ExgMsg.GnssData(0, LocalDateTime.of(2026, 12, 4, 8, 30, 0).plusSeconds(i * 10L), 114.057865,
                22.543096, 60, 60, 1234, 90, 30, 3, 0);
    }

    @Test
    void loginLocationPostQueryRoundTripAndReconcile() throws Exception {
        upper.start();
        link.start();
        await().atMost(Duration.ofSeconds(10)).until(() -> link.loggedIn() && upper.isDownLinkOk());
        assertThat(link.status().downLinkConnected()).isTrue();

        for (int i = 0; i < 5; i++) {
            assertThat(link.sendLocation("粤B12345", 2, gnss(i))).isTrue();
        }
        await().atMost(Duration.ofSeconds(5)).until(() -> upper.realtimePoints() == 5);
        assertThat(upper.locations().getLast().<ExgMsg.GnssData>getData().lat).isEqualTo(22.543096);

        // 上级查岗 → 链路把它交给业务（存待办）→ 值班人员回答 → 0x1301 信息 ID 原样带回
        long infoId = upper.postQuery("请报告今日值班人员");
        await().atMost(Duration.ofSeconds(5)).until(() -> downlinks.stream()
                .anyMatch(m -> m.getMsgId() == Jt809Message.DOWN_PLATFORM_MSG));
        PlatformMsg query = downlinks.stream().filter(m -> m.getMsgId() == Jt809Message.DOWN_PLATFORM_MSG)
                .findFirst().orElseThrow().getBody();
        PlatformMsg.PostQuery q = query.getData();
        assertThat(q.infoId).isEqualTo(infoId);
        assertThat(q.content).isEqualTo("请报告今日值班人员");
        link.send(Jt809Message.UP_PLATFORM_MSG, new PlatformMsg(PlatformMsg.POST_QUERY_ACK,
                new PlatformMsg.PostQuery(q.objectType, q.objectId, q.infoId, "值班员张三")));
        await().atMost(Duration.ofSeconds(5)).until(() -> !upper.answers().isEmpty());
        assertThat(upper.answers().getFirst().infoId).isEqualTo(infoId);
        assertThat(upper.answers().getFirst().content).isEqualTo("值班员张三");

        // 督办
        long supervisionId = upper.urgeTodo("粤B12345", 2, VehicleBodies.WARN_OVERSPEED, 30);
        await().atMost(Duration.ofSeconds(5)).until(() -> downlinks.stream()
                .anyMatch(m -> m.getMsgId() == Jt809Message.DOWN_WARN_MSG));
        VehicleMsg urge = downlinks.stream().filter(m -> m.getMsgId() == Jt809Message.DOWN_WARN_MSG).findFirst()
                .orElseThrow().getBody();
        assertThat(urge.<VehicleBodies.UrgeTodo>getData().supervisionId).isEqualTo(supervisionId);

        // 0x9101 数量通知：和自己发出的数量对账
        Thread.sleep(1100);
        upper.notifyTotal(60);
        await().atMost(Duration.ofSeconds(5)).until(() -> link.status().lastReconcile() != null);
        assertThat(link.status().lastReconcile()).contains("上级收到 5 条，我方发出 5 条，差 0 条");
    }

    @Test
    void locationsBufferedWhileUpperDownAreResentAfterLogin() throws Exception {
        link.start();
        for (int i = 0; i < 12; i++) {
            assertThat(link.sendLocation(i % 2 == 0 ? "粤B12345" : "粤B67890", 2, gnss(i))).isFalse();
        }
        link.sendHistory("粤B12345", 2, gnss(20));
        assertThat(link.status().buffered()).isEqualTo(13);

        upper.start();
        // 主链路退避重连（首次 3 秒左右）后登录，用 0x1203 补报，每条 0x1203 只放同一辆车
        await().atMost(Duration.ofSeconds(20)).until(() -> upper.historyPoints() == 13);
        assertThat(link.status().buffered()).isZero();
        assertThat(link.status().resent()).isEqualTo(13);
        assertThat(upper.realtimePoints()).isZero();
    }

    @Test
    void wrongPasswordIsRejected() throws Exception {
        link.stop();
        link = new LowerLink(new LowerLink.Settings("错误口令", "127.0.0.1", mainPort, 66, "wrong", "127.0.0.1",
                TestSupport.freePort(), "127.0.0.1", 10, CONFIG, 10), netty.group(), downlinks::add, Clock.systemUTC(),
                OutboundGuard.permitAll());
        upper.start();
        link.start();
        await().atMost(Duration.ofSeconds(5)).until(() -> link.status().lastError() != null);
        assertThat(link.status().lastError()).contains("密码错误");
        assertThat(link.loggedIn()).isFalse();
    }
}

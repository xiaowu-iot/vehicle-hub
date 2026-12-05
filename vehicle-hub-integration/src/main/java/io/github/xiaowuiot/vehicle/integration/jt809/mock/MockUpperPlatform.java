package io.github.xiaowuiot.vehicle.integration.jt809.mock;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.protocol.jt809.Jt809Config;
import io.github.xiaowuiot.protocol.jt809.body.ExgMsg;
import io.github.xiaowuiot.protocol.jt809.body.VehicleMsg;
import io.github.xiaowuiot.protocol.jt809.link.Jt809UpperPlatform;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.integration.IntegrationError;
import io.github.xiaowuiot.vehicle.integration.IntegrationProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 模拟上级平台：没有真实的政府监管平台时联调、演示下级对接用（{@code vh.integration.jt809.mock-upper.enabled=true}）。
 * <p>
 * 直接用协议库的 {@link Jt809UpperPlatform}；在后台新建一条 809 链路，上级地址填 127.0.0.1 和这里的端口、
 * 用户名口令接入码填这里的配置，就能看到登录、定位上报，并从这里发起查岗、督办、拍照。默认只监听本机。
 */
@Slf4j
@Component
@ConditionalOnHubRole(HubRole.INTEGRATION)
@ConditionalOnProperty(prefix = "vh.integration.jt809.mock-upper", name = "enabled", havingValue = "true")
public class MockUpperPlatform implements SmartLifecycle {

    /**
     * 模拟上级的状态。
     *
     * @param recentLocations 最近收到的实时定位（最多 20 条）
     * @param answers         收到的查岗应答
     * @param received        收到的报警、督办应答、拍照应答、静态信息（最近 20 条）
     */
    public record Status(int port, long userId, long accessCode, boolean downLinkConnected, long realtimePoints,
                         long historyPoints, List<String> recentLocations, List<String> answers, List<String> received) {
    }

    private final IntegrationProperties.MockUpper props;
    private final Jt809UpperPlatform upper;
    private volatile boolean running;

    public MockUpperPlatform(IntegrationProperties props) {
        this.props = props.getJt809().getMockUpper();
        Jt809Config config = new Jt809Config(this.props.getAccessCode(), this.props.isEncrypt(), this.props.getM1(),
                this.props.getIa1(), this.props.getIc1()).v2019(this.props.isV2019());
        this.upper = new Jt809UpperPlatform(this.props.getPort(), this.props.getUserId(), this.props.getPassword(), config);
        this.upper.setBindAddress(this.props.getBindAddress());
    }

    @Override
    public void start() {
        try {
            upper.start();
            running = true;
            log.warn("809 模拟上级平台已启动（仅供联调演示）：{}:{}，用户名 {}，接入码 {}", props.getBindAddress(),
                    props.getPort(), props.getUserId(), props.getAccessCode());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            log.error("809 模拟上级平台启动失败（端口 {} 被占用？）", props.getPort(), e);
        }
    }

    @Override
    public void stop() {
        if (running) {
            upper.stop();
            running = false;
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    public Status status() {
        return new Status(props.getPort(), props.getUserId(), props.getAccessCode(), upper.isDownLinkOk(),
                upper.realtimePoints(), upper.historyPoints(),
                last(upper.locations().stream().map(MockUpperPlatform::describe).toList()),
                last(upper.answers().stream().map(a -> Messages.get("jt809.mock.answer", String.valueOf(a.infoId), a.content)).toList()),
                last(upper.received().stream().map(MockUpperPlatform::describe).toList()));
    }

    public long postQuery(String question) {
        return call(() -> upper.postQuery(question));
    }

    public long sendInfo(String content) {
        return call(() -> upper.sendInfo(content));
    }

    public long urgeTodo(String plate, int color, int warnType, int deadlineMinutes) {
        return call(() -> upper.urgeTodo(plate, color, warnType, deadlineMinutes));
    }

    public void takePhoto(String plate, int color) {
        call(() -> {
            upper.takePhoto(plate, color);
            return 0L;
        });
    }

    public void requestStaticInfo(String plate, int color) {
        call(() -> {
            upper.requestStaticInfo(plate, color);
            return 0L;
        });
    }

    public void notifyTotal(int seconds) {
        call(() -> {
            upper.notifyTotal(seconds);
            return 0L;
        });
    }

    private long call(java.util.function.LongSupplier action) {
        try {
            return action.getAsLong();
        } catch (IllegalStateException e) {
            // 协议库在从链路没建立时抛 IllegalStateException
            throw new BizException(IntegrationError.JT809_SUBORDINATE_OFFLINE, Messages.get("jt809.mock.prefix", e.getMessage()));
        }
    }

    private static String describe(VehicleMsg m) {
        Object data = m.getData();
        if (m instanceof ExgMsg && data instanceof ExgMsg.GnssData g) {
            return m.getPlate().trim() + " " + g;
        }
        return m.getPlate().trim() + " 0x%04X ".formatted(m.getSubType()) + data;
    }

    private static List<String> last(List<String> list) {
        return list.size() <= 20 ? list : list.subList(list.size() - 20, list.size());
    }
}

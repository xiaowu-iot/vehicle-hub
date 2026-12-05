package io.github.xiaowuiot.vehicle.access.session;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;

import io.github.xiaowuiot.protocol.codec.session.Session;
import io.github.xiaowuiot.protocol.codec.session.SessionListener;
import io.github.xiaowuiot.vehicle.access.metrics.AccessMetrics;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.DeviceConnected;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.DeviceDisconnected;
import io.netty.channel.Channel;
import io.netty.util.AttributeKey;
import lombok.RequiredArgsConstructor;

import java.time.Clock;

/**
 * 会话上下线 → {@link DeviceConnected} / {@link DeviceDisconnected}。
 * <p>
 * 几个要点：
 * <ul>
 *   <li>上线事件不在 {@link #onOnline} 里发：协议库登记会话时，808 的版本等会话属性还没写进去。
 *       由各接入服务在会话初始化完成后显式调用 {@link #online}，事件里的会话信息才完整，
 *       并且保证排在这条连接后续数据之前。</li>
 *   <li>真正断线的原因（心跳超时、连接异常……）只在 {@link #onDisconnect} 里有，所以断线事件在那里发；
 *       {@link #onOffline} 只处理连接还活着就下线的情况（被新连接顶替、32960 登出）。</li>
 * </ul>
 */
@RequiredArgsConstructor
public class SessionEventPublisher implements SessionListener {

    /** 连接没断但会话下线时（例如 32960 车辆登出），在连接上记下原因。 */
    public static final AttributeKey<String> OFFLINE_REASON = AttributeKey.valueOf("vh.access.offlineReason");

    private final EventBus bus;
    private final DeviceResolver resolver;
    private final LocalSessionRegistry registry;
    private final AccessMetrics metrics;
    private final Clock clock;

    /** 会话初始化完成，发上线事件。 */
    public void online(Session session) {
        AccessProtocol protocol = protocolOf(session.getProtocol());
        bus.publish(new DeviceConnected(resolver.resolve(protocol, session.getDeviceId()), registry.view(session),
                clock.instant()));
    }

    @Override
    public void onOnline(Session session) {
        metrics.sessionOpened(protocolOf(session.getProtocol()));
    }

    @Override
    public void onOffline(Session session, boolean replaced) {
        AccessProtocol protocol = protocolOf(session.getProtocol());
        metrics.sessionClosed(protocol);
        if (replaced) {
            publishOffline(protocol, session.getDeviceId(), Messages.get("access.session.replaced"));
        } else if (session.getChannel().isActive()) {
            String reason = session.getChannel().attr(OFFLINE_REASON).getAndSet(null);
            publishOffline(protocol, session.getDeviceId(), reason != null ? reason : Messages.get("access.session.closed"));
        }
        // 连接已断开的情况交给 onDisconnect，那里才拿得到断开原因
    }

    @Override
    public void onDisconnect(String protocol, Channel channel, String deviceId, String reason) {
        if (deviceId != null) {
            publishOffline(protocolOf(protocol), deviceId, reason);
        }
    }

    private void publishOffline(AccessProtocol protocol, String terminalId, String reason) {
        bus.publish(new DeviceDisconnected(resolver.resolve(protocol, terminalId), protocol.protocol(), reason,
                clock.instant()));
    }

    private static AccessProtocol protocolOf(String sessionName) {
        return AccessProtocol.ofSessionName(sessionName).orElse(AccessProtocol.JT808);
    }
}

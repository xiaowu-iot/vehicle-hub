package io.github.xiaowuiot.vehicle.access.session;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;

import io.github.xiaowuiot.protocol.codec.session.Session;
import io.github.xiaowuiot.protocol.codec.session.SessionManager;
import io.github.xiaowuiot.protocol.jt808.Jt808Header;
import io.github.xiaowuiot.protocol.jt808.server.Jt808CommandSender;
import io.github.xiaowuiot.vehicle.access.support.Values;
import io.github.xiaowuiot.vehicle.core.device.DeviceSession;
import io.github.xiaowuiot.vehicle.core.device.SessionRegistry;
import lombok.extern.slf4j.Slf4j;

import java.time.Instant;
import java.util.Collection;
import java.util.Optional;

/**
 * 单机版会话登记表：直接读本节点所有接入服务共用的 {@link SessionManager}。
 * <p>
 * 会话本身由协议库维护（重连顶替、旧连接晚到的断开事件都处理好了），这里只做视图转换，不另存一份，避免两边不一致。
 */
@Slf4j
public class LocalSessionRegistry implements SessionRegistry {

    private final SessionManager sessions;
    private final String nodeId;

    public LocalSessionRegistry(SessionManager sessions, String nodeId) {
        this.sessions = sessions;
        this.nodeId = nodeId;
    }

    /** 底层会话管理器，接入服务装配时用。 */
    public SessionManager manager() {
        return sessions;
    }

    @Override
    public Optional<DeviceSession> find(String terminalId) {
        return Optional.ofNullable(sessions.get(terminalId)).filter(Session::isActive).map(this::view);
    }

    @Override
    public Collection<DeviceSession> all() {
        return sessions.all().stream().filter(Session::isActive).map(this::view).toList();
    }

    @Override
    public int count() {
        return sessions.size();
    }

    @Override
    public boolean disconnect(String terminalId, String reason) {
        Session session = sessions.get(terminalId);
        if (session == null) {
            return false;
        }
        log.info("平台主动断开终端 {}：{}", terminalId, reason);
        SessionManager.closeReason(session.getChannel(), reason == null ? Messages.get("access.session.kickedByPlatform") : reason);
        session.close();
        return true;
    }

    /** 协议库会话 → core 视图。 */
    public DeviceSession view(Session session) {
        AccessProtocol protocol = AccessProtocol.ofSessionName(session.getProtocol()).orElse(AccessProtocol.JT808);
        return new DeviceSession(session.getDeviceId(), protocol.protocol(), protocolVersion(protocol, session), nodeId,
                Values.address(session.getChannel().remoteAddress()), Instant.ofEpochMilli(session.getCreateTime()),
                Instant.ofEpochMilli(session.getLastActiveTime()));
    }

    private static String protocolVersion(AccessProtocol protocol, Session session) {
        return switch (protocol) {
            case JT808 -> {
                Jt808Header template = session.getAttribute(Jt808CommandSender.HEADER_TEMPLATE);
                yield template == null ? null : String.valueOf(template.getVersion().year());
            }
            case GB32960 -> "2016";
            case HJ1239 -> "2021";
        };
    }
}

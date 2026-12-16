package io.github.xiaowuiot.vehicle.access.session;

import io.github.xiaowuiot.protocol.codec.proxy.RealAddress;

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
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 单机版会话登记表：直接读本节点所有接入服务共用的 {@link SessionManager}。
 * <p>
 * 会话本身由协议库维护（重连顶替、旧连接晚到的断开事件都处理好了），这里只做视图转换，不另存一份，避免两边不一致。
 * 不是「一条连接一台设备」的协议（国标 SIP 走 UDP 时所有设备共用一个通道）有自己的会话表，以 {@link SessionSource} 挂进来。
 */
@Slf4j
public class LocalSessionRegistry implements SessionRegistry {

    private final SessionManager sessions;
    private final String nodeId;
    private final List<SessionSource> sources = new CopyOnWriteArrayList<>();

    public LocalSessionRegistry(SessionManager sessions, String nodeId) {
        this.sessions = sessions;
        this.nodeId = nodeId;
    }

    /** 底层会话管理器，接入服务装配时用。 */
    public SessionManager manager() {
        return sessions;
    }

    public String nodeId() {
        return nodeId;
    }

    /** 挂上一个自己维护会话的接入服务。 */
    public void addSource(SessionSource source) {
        sources.add(source);
    }

    @Override
    public Optional<DeviceSession> find(String terminalId) {
        Optional<DeviceSession> local = Optional.ofNullable(sessions.get(terminalId)).filter(Session::isActive)
                .map(this::view);
        if (local.isPresent() || sources.isEmpty()) {
            return local;
        }
        for (SessionSource s : sources) {
            Optional<DeviceSession> found = s.find(terminalId);
            if (found.isPresent()) {
                return found;
            }
        }
        return Optional.empty();
    }

    @Override
    public Collection<DeviceSession> all() {
        List<DeviceSession> out = new ArrayList<>(sessions.all().stream().filter(Session::isActive).map(this::view).toList());
        sources.forEach(s -> out.addAll(s.all()));
        return out;
    }

    @Override
    public int count() {
        return sessions.size() + sources.stream().mapToInt(SessionSource::count).sum();
    }

    @Override
    public boolean disconnect(String terminalId, String reason) {
        Session session = sessions.get(terminalId);
        if (session == null) {
            String why = reason == null ? Messages.get("access.session.kickedByPlatform") : reason;
            return sources.stream().anyMatch(s -> s.disconnect(terminalId, why));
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
                Values.address(RealAddress.of(session.getChannel())), Instant.ofEpochMilli(session.getCreateTime()),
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
            case HJ1322 -> "2023";
            case GB28181 -> null;
        };
    }
}

package io.github.xiaowuiot.vehicle.access.session;

import io.github.xiaowuiot.protocol.gb28181.server.Gb28181SipServer;
import io.github.xiaowuiot.protocol.gb32960.server.Gb32960Server;
import io.github.xiaowuiot.protocol.jt808.server.Jt808CommandSender;
import io.github.xiaowuiot.vehicle.core.device.Protocol;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 本模块接入的协议：协议库会话里的协议名 ↔ core 的 {@link Protocol}。
 * <p>
 * 所有接入服务共用一个 {@code SessionManager}，靠协议名区分会话属于哪个服务（停服时只关自己的连接）。
 */
public enum AccessProtocol {

    JT808(Jt808CommandSender.PROTOCOL, Protocol.JT808),
    GB32960(Gb32960Server.Dialect.GB32960.protocol(), Protocol.GB32960),
    HJ1239(Gb32960Server.Dialect.HJ1239.protocol(), Protocol.HJ1239),
    HJ1322(Gb32960Server.Dialect.HJ1322.protocol(), Protocol.HJ1322),
    GB28181(Gb28181SipServer.PROTOCOL, Protocol.GB28181);

    private static final Map<String, AccessProtocol> BY_NAME = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(AccessProtocol::sessionName, Function.identity()));

    private final String sessionName;
    private final Protocol protocol;

    AccessProtocol(String sessionName, Protocol protocol) {
        this.sessionName = sessionName;
        this.protocol = protocol;
    }

    /** 协议库会话里的协议名。 */
    public String sessionName() {
        return sessionName;
    }

    public Protocol protocol() {
        return protocol;
    }

    public static Optional<AccessProtocol> ofSessionName(String name) {
        return Optional.ofNullable(BY_NAME.get(name));
    }
}

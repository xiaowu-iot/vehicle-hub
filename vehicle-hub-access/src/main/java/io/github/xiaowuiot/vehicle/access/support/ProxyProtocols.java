package io.github.xiaowuiot.vehicle.access.support;

import io.github.xiaowuiot.protocol.codec.proxy.ProxyProtocol;
import io.github.xiaowuiot.vehicle.core.config.ProxyProtocolProperties;

/** 端口配置里的 {@code proxy-protocol} → 协议库的 {@link ProxyProtocol}。 */
public final class ProxyProtocols {

    private ProxyProtocols() {
    }

    /**
     * @return 没打开时为 null（协议库按以前的方式处理连接）
     * @throws IllegalArgumentException 可信地址格式不对（启动时就报出来）
     */
    public static ProxyProtocol of(ProxyProtocolProperties p) {
        if (p == null || !p.isEnabled()) {
            return null;
        }
        return ProxyProtocol.of(p.getTrustedProxies(), p.isAllowDirect(),
                p.getHeaderTimeout() == null ? 0 : p.getHeaderTimeout().toMillis());
    }
}

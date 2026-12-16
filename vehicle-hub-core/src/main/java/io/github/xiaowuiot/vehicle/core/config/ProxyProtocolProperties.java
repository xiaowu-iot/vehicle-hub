package io.github.xiaowuiot.vehicle.core.config;

import lombok.Data;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 一个 TCP 接入端口的 PROXY 协议设置（各端口的 {@code proxy-protocol}）。前面有 HAProxy / 云负载均衡做 TLS 卸载时打开，
 * 平台从负载均衡加的 PROXY 头（v1 文本或 v2 二进制，自动识别）里拿设备真实地址。默认关闭，关闭时行为和以前完全一样。
 */
@Data
public class ProxyProtocolProperties {

    /** 打开后，来自可信负载均衡的连接必须先发 PROXY 头 */
    private boolean enabled = false;

    /**
     * 可信负载均衡的地址或 IP 段（如 10.0.0.0/8、100.64.0.0/10），只有这些来源的 PROXY 头才认。
     * 为空表示任何来源都可信，只在端口不对公网开放（只有负载均衡能连到）时这样配
     */
    private List<String> trustedProxies = new ArrayList<>();

    /**
     * 不在可信地址里的连接是否允许直连（按连接本身的地址处理，发来的 PROXY 头不认）。
     * 一部分终端走负载均衡、一部分直连平台时打开；只走负载均衡时保持关闭，其他来源一律断开
     */
    private boolean allowDirect = false;

    /** 负载均衡的连接连上后多久没发完 PROXY 头就断开 */
    private Duration headerTimeout = Duration.ofSeconds(5);
}

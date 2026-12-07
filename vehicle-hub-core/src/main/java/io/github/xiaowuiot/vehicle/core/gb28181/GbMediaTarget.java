package io.github.xiaowuiot.vehicle.core.gb28181;

import java.util.Objects;

/**
 * 点播时设备推流的目标：流媒体服务器的收流地址。
 *
 * @param ip        设备能访问到的地址（NAT 后面填公网地址），写进 SDP 的 c= 行
 * @param port      收流端口
 * @param ssrc      10 位十进制 SSRC，写进 SDP 的 y= 行
 * @param transport 传输方式
 */
public record GbMediaTarget(String ip, int port, String ssrc, Transport transport) {

    public GbMediaTarget {
        Objects.requireNonNull(ip, "ip");
        Objects.requireNonNull(ssrc, "ssrc");
        Objects.requireNonNull(transport, "transport");
        if (port <= 0 || port > 65535) {
            throw new IllegalArgumentException("port: " + port);
        }
    }

    /** 媒体流传输方式，站在平台收流端看。 */
    public enum Transport {
        /** RTP over UDP */
        UDP,
        /** TCP 被动：流媒体服务器监听，设备连上来推 */
        TCP_PASSIVE
    }
}

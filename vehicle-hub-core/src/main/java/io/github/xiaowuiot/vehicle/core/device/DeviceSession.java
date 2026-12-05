package io.github.xiaowuiot.vehicle.core.device;

import java.time.Instant;

/**
 * 一条在线的终端连接。
 *
 * @param terminalId      终端号
 * @param protocol        接入协议
 * @param protocolVersion 协议版本，如 808 的 2011 / 2013 / 2019
 * @param nodeId          所在接入节点
 * @param remoteAddress   终端地址 ip:port
 * @param connectedAt     连接时间
 * @param lastActiveAt    最后一次收到数据的时间
 */
public record DeviceSession(String terminalId, Protocol protocol, String protocolVersion, String nodeId,
                            String remoteAddress, Instant connectedAt, Instant lastActiveAt) {
}

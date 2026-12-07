package io.github.xiaowuiot.vehicle.core.gb28181;

/**
 * SIP 服务的运行状态和生效的设置（系统设置 + 配置文件合并后），「国标接入」页面展示用。
 *
 * @param port               实际监听的端口（没启动为 0）
 * @param defaultPasswordSet 设置了默认密码（密码本身不返回）
 * @param restartRequired    服务编码、域、地址、端口改过，要重启接入服务才生效
 */
public record GbServerStatus(boolean running, String serverId, String domain, String host, int port, boolean udp,
                             boolean tcp, boolean defaultPasswordSet, boolean autoRegister, String authAlgorithm,
                             int positionInterval, int keepaliveTimeoutSeconds, int onlineDevices,
                             boolean restartRequired) {
}

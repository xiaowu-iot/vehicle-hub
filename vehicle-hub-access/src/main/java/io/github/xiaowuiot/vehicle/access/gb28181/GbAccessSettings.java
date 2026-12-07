package io.github.xiaowuiot.vehicle.access.gb28181;

/**
 * 国标接入设置的一份快照（{@link GbAccessSettingsSource} 每次现取）。
 *
 * @param serverId         平台 20 位 SIP 服务编码（启动时读取）
 * @param domain           SIP 域（启动时读取）
 * @param host             Via、Contact 里的平台地址（启动时读取）
 * @param port             SIP 端口（启动时读取）
 * @param defaultPassword  没有单独密码的设备用的注册密码
 * @param autoRegister     未登记设备凭默认密码自动接入
 * @param authAlgorithm    注册挑战要求的摘要算法 MD5 / SHA-256
 * @param positionInterval 移动位置订阅间隔（秒），0 不订阅
 */
public record GbAccessSettings(String serverId, String domain, String host, int port, String defaultPassword,
                               boolean autoRegister, String authAlgorithm, int positionInterval) {
}

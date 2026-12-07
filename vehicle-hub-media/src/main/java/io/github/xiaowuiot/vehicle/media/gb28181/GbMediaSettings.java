package io.github.xiaowuiot.vehicle.media.gb28181;

import io.github.xiaowuiot.vehicle.core.gb28181.GbMediaTarget;

/**
 * 国标点播设置的快照。
 *
 * @param mediaIp   设备推流的目标地址（写进 SDP）
 * @param transport 推流方式
 * @param app       ZLMediaKit 上的应用名
 * @param domain    生成 SSRC 用的 SIP 域
 */
public record GbMediaSettings(boolean enabled, String mediaIp, GbMediaTarget.Transport transport, String app,
                              String domain) {
}

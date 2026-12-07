package io.github.xiaowuiot.vehicle.core.gb28181;

/**
 * 点播成功后的会话。
 *
 * @param callId 挂断用
 * @param ssrc   设备实际用的 SSRC（有的设备不按平台给的来，以设备应答为准）
 */
public record GbInvite(String deviceId, String channelId, String callId, String ssrc) {
}

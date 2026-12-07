package io.github.xiaowuiot.vehicle.core.device;

/**
 * 平台支持的协议。终端号在不同协议里含义不同：808 / 1078 是终端手机号（SIM 卡号），32960 / HJ 1239 是 VIN，
 * GB/T 28181 是 20 位国标设备编码。
 */
public enum Protocol {
    /** JT/T 808 定位终端，含主动安全扩展和 GB/T 19056 行驶记录仪透传 */
    JT808,
    /** JT/T 1078 音视频码流 */
    JT1078,
    /** JT/T 809 平台间互联 */
    JT809,
    /** GB/T 32960 新能源车 */
    GB32960,
    /** HJ 1239 重型柴油车排放 */
    HJ1239,
    /** GB/T 28181 视频监控设备（车载云台、球机、车载 NVR），信令在接入角色，媒体交给 ZLMediaKit */
    GB28181
}

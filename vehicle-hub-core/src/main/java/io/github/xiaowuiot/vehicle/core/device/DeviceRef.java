package io.github.xiaowuiot.vehicle.core.device;

import java.util.Objects;

/**
 * 一台终端在平台里的身份：接入层只认终端号，平台把它对到档案（设备、车辆、组织）上。
 * 事件里都带这个对象，下游不用再查库就能按车辆、按组织过滤。
 *
 * @param terminalId 终端号：808 为终端手机号，32960 / HJ 1239 为 VIN
 * @param deviceId   设备档案 ID，未建档为空
 * @param vehicleId  绑定的车辆 ID，未绑定为空
 * @param plateNo    车牌号
 * @param plateColor 车牌颜色，按 JT/T 415：1 蓝 2 黄 3 黑 4 白 9 其他
 * @param vin        车架号
 * @param orgId      所属组织 ID，用于数据权限
 */
public record DeviceRef(String terminalId, Long deviceId, Long vehicleId, String plateNo,
                        Integer plateColor, String vin, Long orgId) {

    public DeviceRef {
        Objects.requireNonNull(terminalId, "terminalId");
    }

    /** 还没有建档的终端。 */
    public static DeviceRef unregistered(String terminalId) {
        return new DeviceRef(terminalId, null, null, null, null, null, null);
    }

    public boolean registered() {
        return deviceId != null;
    }

    public boolean bound() {
        return vehicleId != null;
    }

    /** 展示用名称：有车牌用车牌，否则用终端号。 */
    public String displayName() {
        return plateNo != null && !plateNo.isBlank() ? plateNo : terminalId;
    }
}

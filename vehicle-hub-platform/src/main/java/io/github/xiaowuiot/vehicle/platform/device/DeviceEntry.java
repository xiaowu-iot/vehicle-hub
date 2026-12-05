package io.github.xiaowuiot.vehicle.platform.device;

import io.github.xiaowuiot.vehicle.core.device.DeviceRef;

/**
 * 缓存里的一台终端：对外的 {@link DeviceRef} 加上鉴权、传感器解析要用的字段。
 *
 * @param modelId 终端型号，解析传感器数据时按型号找模板
 */
public record DeviceEntry(DeviceRef ref, DeviceStatus status, String authCode, String protocolVersion, Long modelId,
                          String imei, String firmwareVersion) {

    public static DeviceEntry unregistered(String terminalId) {
        return new DeviceEntry(DeviceRef.unregistered(terminalId), null, null, null, null, null, null);
    }

    public boolean registered() {
        return ref.registered();
    }

    public boolean enabled() {
        return status == DeviceStatus.ACTIVE;
    }

    public DeviceEntry withAuth(String code, String version) {
        return new DeviceEntry(ref, status, code, version != null ? version : protocolVersion, modelId, imei,
                firmwareVersion);
    }

    public DeviceEntry withFirmware(String imei, String firmwareVersion) {
        return new DeviceEntry(ref, status, authCode, protocolVersion, modelId, imei, firmwareVersion);
    }
}

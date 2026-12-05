package io.github.xiaowuiot.vehicle.platform.device;

/**
 * 终端状态。停用的终端不能注册和鉴权（连上来也会被拒），报废的只保留档案。
 */
public enum DeviceStatus {
    ACTIVE, DISABLED, RETIRED
}

package io.github.xiaowuiot.vehicle.core.device;

import java.util.Optional;

/**
 * 终端档案目录（SPI）：接入层和互联模块通过它把终端号对到车辆。由平台模块实现，实现必须带缓存——
 * 每条上行消息都会调用。档案变更后实现方负责让缓存失效。
 */
public interface DeviceDirectory {

    /** 按终端号查；未建档返回 {@link DeviceRef#unregistered(String)}，不会返回空。 */
    DeviceRef resolve(String terminalId);

    /** 按 VIN 查（32960 / HJ 1239）。 */
    Optional<DeviceRef> findByVin(String vin);

    /** 按车辆查绑定的主终端。 */
    Optional<DeviceRef> findByVehicle(long vehicleId);

    /** 按车牌查（809 上级下发的请求只带车牌和颜色）。 */
    Optional<DeviceRef> findByPlate(String plateNo, Integer plateColor);

    /** 没有平台模块时的兜底实现：所有终端都当作未建档。 */
    DeviceDirectory NONE = new DeviceDirectory() {
        @Override
        public DeviceRef resolve(String terminalId) {
            return DeviceRef.unregistered(terminalId);
        }

        @Override
        public Optional<DeviceRef> findByVin(String vin) {
            return Optional.empty();
        }

        @Override
        public Optional<DeviceRef> findByVehicle(long vehicleId) {
            return Optional.empty();
        }

        @Override
        public Optional<DeviceRef> findByPlate(String plateNo, Integer plateColor) {
            return Optional.empty();
        }
    };
}

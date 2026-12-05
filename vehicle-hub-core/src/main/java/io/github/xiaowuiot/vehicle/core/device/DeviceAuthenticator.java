package io.github.xiaowuiot.vehicle.core.device;

/**
 * 808 终端注册和鉴权（SPI），由平台模块实现：未登记终端怎么处理（自动建档 / 待审核 / 拒绝）是平台策略，接入层不关心。
 */
public interface DeviceAuthenticator {

    RegistrationResult register(Registration registration);

    boolean authenticate(String terminalId, String authCode, String imei, String softwareVersion);

    /**
     * 终端注册请求（0x0100）。
     *
     * @param terminalId      终端手机号
     * @param protocolVersion 2011 / 2013 / 2019
     * @param provinceId      省域 ID
     * @param cityId          市县域 ID
     * @param makerId         制造商 ID
     * @param model           终端型号
     * @param deviceNo        终端 ID
     * @param plateColor      车牌颜色
     * @param plateNo         车牌号或 VIN
     * @param remoteAddress   终端地址
     */
    record Registration(String terminalId, String protocolVersion, int provinceId, int cityId, String makerId,
                        String model, String deviceNo, int plateColor, String plateNo, String remoteAddress) {
    }

    /**
     * 注册结果。result 取值按 0x8100：0 成功，1 车辆已被注册，2 数据库中无该车辆，3 终端已被注册，4 数据库中无该终端。
     */
    record RegistrationResult(int result, String authCode) {

        public static final int SUCCESS = 0;
        public static final int VEHICLE_REGISTERED = 1;
        public static final int NO_VEHICLE = 2;
        public static final int TERMINAL_REGISTERED = 3;
        public static final int NO_TERMINAL = 4;

        public static RegistrationResult success(String authCode) {
            return new RegistrationResult(SUCCESS, authCode);
        }

        public static RegistrationResult fail(int result) {
            return new RegistrationResult(result, null);
        }

        public boolean ok() {
            return result == SUCCESS;
        }
    }
}

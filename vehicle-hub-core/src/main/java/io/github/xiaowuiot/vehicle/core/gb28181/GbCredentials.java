package io.github.xiaowuiot.vehicle.core.gb28181;

/**
 * 国标设备注册凭据（SPI），由平台模块实现（国标设备表里的单独密码、启停状态）。
 * <p>
 * 可能查库，接入层在虚拟线程里调用，不在 IO 线程上；实现应带缓存。
 * 设备没有单独密码时用「国标接入」设置里的默认密码，这由接入层处理。
 */
@FunctionalInterface
public interface GbCredentials {

    Lookup lookup(String deviceId);

    /**
     * @param password 设备自己的密码，为空表示用默认密码
     */
    record Lookup(Status status, String password) {

        public static Lookup unknown() {
            return new Lookup(Status.UNKNOWN, null);
        }
    }

    enum Status {
        /** 已登记、启用 */
        ALLOWED,
        /** 没登记：按「自动接入」设置决定放不放行 */
        UNKNOWN,
        /** 已停用 */
        DISABLED
    }

    /** 没有平台模块时：所有设备都当作未登记。 */
    GbCredentials NONE = deviceId -> Lookup.unknown();
}

package io.github.xiaowuiot.vehicle.platform.shadow;

import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.device.Protocol;
import io.github.xiaowuiot.vehicle.core.model.DriverIdentity;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.core.model.SafetyAlarm;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * 设备影子：一台终端的最新状态。不可变，每次更新换一个新实例，读的一方（接口、WebSocket）不用加锁。
 *
 * @param device          终端与车辆（取自最近一条事件）
 * @param onlineChangedAt 最近一次上线 / 下线时间
 * @param position        最后位置（按定位时间取最新，补传的旧点不会覆盖）
 * @param locatedAt       收到最后位置的时间
 * @param safetyAlarm     最近一次主动安全报警
 * @param energy          32960 / HJ 1239 最新数据（按信息类型合并）
 * @param sensors         透传 / 附加信息按传感器模板解析出的最新值
 * @param driver          当前驾驶员（最近一次插拔卡）
 * @param activeAt        最后收到任何数据的时间
 */
public record DeviceShadow(DeviceRef device, boolean online, Instant onlineChangedAt, Protocol protocol,
                           String remoteAddress, Position position, Instant locatedAt, SafetyAlarm safetyAlarm,
                           Map<String, Object> energy, Map<String, Object> sensors, DriverIdentity driver,
                           Instant activeAt) {

    /** 速度超过这个值算行驶，低于它算停车（GPS 静止时速度会在 0~1 之间跳）。 */
    public static final double MOVING_SPEED = 1.0;

    public DeviceShadow {
        energy = energy == null ? Map.of() : Map.copyOf(energy);
        sensors = sensors == null ? Map.of() : Map.copyOf(sensors);
    }

    public static DeviceShadow empty(DeviceRef device) {
        return new DeviceShadow(device, false, null, null, null, null, null, null, null, null, null, null);
    }

    public String terminalId() {
        return device.terminalId();
    }

    public boolean driving() {
        return online && position != null && position.speed() >= MOVING_SPEED;
    }

    /**
     * 主动安全报警是瞬时事件，报出后这么久内在监控页上算「报警中」。正常车队每车每小时会有几条，
     * 窗口太长大半车队常年标红，看不出真正需要处理的车。
     */
    static final Duration SAFETY_ALARM_WINDOW = Duration.ofMinutes(3);

    /** 终端报警位有值，或最近 3 分钟内有主动安全报警。 */
    public boolean alarming(Instant now) {
        boolean terminal = position != null && position.alarmFlags() != 0;
        boolean safety = safetyAlarm != null && safetyAlarm.occurredAt() != null
                && Duration.between(safetyAlarm.occurredAt(), now).compareTo(SAFETY_ALARM_WINDOW) < 0;
        return online && (terminal || safety);
    }

    public DeviceShadow withDevice(DeviceRef d) {
        return d.equals(device) ? this : new DeviceShadow(d, online, onlineChangedAt, protocol, remoteAddress, position,
                locatedAt, safetyAlarm, energy, sensors, driver, activeAt);
    }

    public DeviceShadow withOnline(boolean value, Instant at, Protocol p, String address) {
        return new DeviceShadow(device, value, at, p != null ? p : protocol, address != null ? address : remoteAddress,
                position, locatedAt, safetyAlarm, energy, sensors, driver, value ? at : activeAt);
    }

    /** 位置只往前走：定位时间早于当前最后位置的（补传、乱序）不覆盖。 */
    public DeviceShadow withPosition(Position p, Instant receivedAt) {
        if (position != null && p.gpsTime() != null && position.gpsTime() != null && p.gpsTime().isBefore(position.gpsTime())) {
            return touch(receivedAt);
        }
        return new DeviceShadow(device, true, onlineChangedAt, protocol, remoteAddress, p, receivedAt, safetyAlarm,
                energy, sensors, driver, receivedAt);
    }

    public DeviceShadow withSafetyAlarm(SafetyAlarm alarm, Instant at) {
        return new DeviceShadow(device, online, onlineChangedAt, protocol, remoteAddress, position, locatedAt, alarm,
                energy, sensors, driver, at);
    }

    public DeviceShadow withEnergy(Map<String, Object> data, Instant at) {
        Map<String, Object> merged = new HashMap<>(energy);
        merged.putAll(data);
        return new DeviceShadow(device, online, onlineChangedAt, protocol, remoteAddress, position, locatedAt,
                safetyAlarm, merged, sensors, driver, at);
    }

    public DeviceShadow withSensors(Map<String, Object> values, Instant at) {
        if (values.isEmpty()) {
            return touch(at);
        }
        Map<String, Object> merged = new HashMap<>(sensors);
        merged.putAll(values);
        return new DeviceShadow(device, online, onlineChangedAt, protocol, remoteAddress, position, locatedAt,
                safetyAlarm, energy, merged, driver, at);
    }

    public DeviceShadow withDriver(DriverIdentity d, Instant at) {
        return new DeviceShadow(device, online, onlineChangedAt, protocol, remoteAddress, position, locatedAt,
                safetyAlarm, energy, sensors, d, at);
    }

    public DeviceShadow touch(Instant at) {
        return new DeviceShadow(device, online, onlineChangedAt, protocol, remoteAddress, position, locatedAt,
                safetyAlarm, energy, sensors, driver, at);
    }
}

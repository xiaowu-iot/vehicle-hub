package io.github.xiaowuiot.vehicle.access.session;

import io.github.xiaowuiot.vehicle.core.device.DeviceSession;

import java.util.Collection;
import java.util.Optional;

/**
 * 自己维护会话的接入服务（会话不是按连接建的），挂到 {@link LocalSessionRegistry} 上，平台看到的在线列表里一并出现。
 */
public interface SessionSource {

    Optional<DeviceSession> find(String terminalId);

    Collection<DeviceSession> all();

    int count();

    /** 平台主动让设备下线，不是本服务的设备返回 false。 */
    boolean disconnect(String terminalId, String reason);
}

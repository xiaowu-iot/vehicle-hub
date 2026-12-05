package io.github.xiaowuiot.vehicle.core.device;

import java.util.Collection;
import java.util.Optional;

/**
 * 在线会话登记表。单机实现直接读接入服务的会话；集群实现放在共享存储里，记录终端连在哪个节点。
 */
public interface SessionRegistry {

    Optional<DeviceSession> find(String terminalId);

    default boolean isOnline(String terminalId) {
        return find(terminalId).isPresent();
    }

    Collection<DeviceSession> all();

    int count();

    /** 主动断开（例如档案被删除、拉黑）。终端不在本节点时由实现转发。 */
    boolean disconnect(String terminalId, String reason);
}

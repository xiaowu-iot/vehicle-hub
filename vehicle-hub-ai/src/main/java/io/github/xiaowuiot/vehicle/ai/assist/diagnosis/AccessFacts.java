package io.github.xiaowuiot.vehicle.ai.assist.diagnosis;

import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.device.DeviceSession;
import io.github.xiaowuiot.vehicle.core.device.RawMessageLog;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.platform.track.TrackPoint;

import java.time.Instant;
import java.util.List;

/**
 * 诊断一台终端时收集到的事实。规则只看这些事实，不碰数据库和网络，方便单测。
 *
 * @param terminalStatus     终端档案状态 ACTIVE / DISABLED / RETIRED，没有档案为空
 * @param session            在线会话，不在线为空
 * @param raw                最近的原始报文，新的在前
 * @param onlineLogs         最近的上下线记录，新的在前
 * @param pending            待审核的注册申请，没有为空
 * @param track              最近一段轨迹点，按时间升序
 * @param registrationPolicy 未登记终端注册策略 AUTO / REVIEW / REJECT
 */
public record AccessFacts(String terminalId, DeviceRef device, String terminalStatus, DeviceSession session,
                          ShadowFacts shadow, List<RawMessageLog.RawMessage> raw, List<OnlineEvent> onlineLogs,
                          PendingFacts pending, List<TrackPoint> track, String registrationPolicy, Instant now) {

    public AccessFacts {
        raw = raw == null ? List.of() : List.copyOf(raw);
        onlineLogs = onlineLogs == null ? List.of() : List.copyOf(onlineLogs);
        track = track == null ? List.of() : List.copyOf(track);
    }

    public record ShadowFacts(boolean online, Instant activeAt, Instant onlineChangedAt, Position position,
                              Instant locatedAt) {
    }

    public record OnlineEvent(boolean online, String reason, Instant at) {
    }

    /**
     * @param status PENDING / APPROVED / REJECTED
     */
    public record PendingFacts(String status, int attempts, Instant lastAttemptAt) {
    }
}

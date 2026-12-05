package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.model.AlarmInfo;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.platform.alarm.AlarmCatalog.AlarmType;
import lombok.Getter;

import java.time.Duration;
import java.time.Instant;

/**
 * 一条未结束的报警（引擎内存里）。只在持有车辆状态锁时修改；落库和发事件用的是它的快照。
 */
@Getter
public final class OpenAlarm {

    private final long id;
    private final String key;
    private final AlarmType type;
    private final DeviceRef device;
    private final Instant startedAt;
    private final Position startPosition;
    private final Long ruleId;
    private final Long fenceId;
    private final String alarmKey;
    private int level;
    private Position lastPosition;
    private Instant lastAt;
    private double maxSpeed;
    private int hits;
    private String detail;
    private Instant endedAt;
    private Position endPosition;
    /** 上次把进度写库的时间（事件时间），用来节流 */
    Instant writtenAt;

    OpenAlarm(long id, String key, AlarmType type, int level, DeviceRef device, Instant startedAt, Position position,
              String detail, Long ruleId, Long fenceId, String alarmKey) {
        this(id, key, type, level, device, startedAt, position, detail, ruleId, fenceId, alarmKey, position, startedAt,
                position == null ? 0 : position.speed(), 1);
    }

    /** 从库里恢复（重启后继续去重）。 */
    OpenAlarm(long id, String key, AlarmType type, int level, DeviceRef device, Instant startedAt, Position position,
              String detail, Long ruleId, Long fenceId, String alarmKey, Position lastPosition, Instant lastAt,
              double maxSpeed, int hits) {
        this.id = id;
        this.key = key;
        this.type = type;
        this.level = level;
        this.device = device;
        this.startedAt = startedAt;
        this.startPosition = position;
        this.detail = detail;
        this.ruleId = ruleId;
        this.fenceId = fenceId;
        this.alarmKey = alarmKey;
        this.lastPosition = lastPosition;
        this.lastAt = lastAt != null ? lastAt : startedAt;
        this.maxSpeed = maxSpeed;
        this.hits = hits;
        this.writtenAt = this.lastAt;
    }

    void touch(Position p, Instant at, String newDetail, int newLevel) {
        hits++;
        if (p != null) {
            lastPosition = p;
            maxSpeed = Math.max(maxSpeed, p.speed());
        }
        if (at != null && at.isAfter(lastAt)) {
            lastAt = at;
        }
        if (newDetail != null) {
            detail = newDetail;
        }
        level = Math.max(level, newLevel);
    }

    void close(Instant at, Position p) {
        endedAt = at == null || at.isBefore(startedAt) ? startedAt : at;
        endPosition = p != null ? p : lastPosition;
    }

    public boolean closed() {
        return endedAt != null;
    }

    public long durationSeconds() {
        Instant end = endedAt != null ? endedAt : lastAt;
        return Math.max(0, Duration.between(startedAt, end).toSeconds());
    }

    /** core 的对外视图：开始位置作为报警位置。 */
    public AlarmInfo info() {
        return new AlarmInfo(id, device, type.source(), type.code(), type.name(), level,
                startPosition != null ? startPosition : lastPosition, startedAt, endedAt, detail);
    }
}

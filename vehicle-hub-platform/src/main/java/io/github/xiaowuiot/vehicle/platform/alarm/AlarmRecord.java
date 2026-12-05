package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.core.model.AlarmInfo;
import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.DynamicUpdate;

import java.time.Instant;

/**
 * 报警记录（读和处置用）。写入由报警引擎用 JDBC 批量完成（见 {@link AlarmStore}）。
 * <p>
 * {@code @DynamicUpdate}：处置时只更新改过的 handle_* 列，不会用旧值覆盖引擎刚写的持续时间、最新位置。
 */
@Getter
@Setter
@Entity
@DynamicUpdate
@Table(name = "vh_alarm")
public class AlarmRecord extends BaseEntity {

    private String terminalId;
    private Long vehicleId;
    private Long orgId;
    private String plateNo;
    @Enumerated(EnumType.STRING)
    private AlarmInfo.Source source;
    private String alarmType;
    private String typeName;
    @Column(name = "alarm_level")
    private int level;
    private String stateKey;
    private Long ruleId;
    private Long fenceId;
    private String alarmKey;
    private Instant startedAt;
    private Instant endedAt;
    private long durationSeconds;
    private Double startLng;
    private Double startLat;
    private Double startSpeed;
    private Double lastLng;
    private Double lastLat;
    private Double lastSpeed;
    private Instant lastAt;
    private Double maxSpeed;
    private int hits;
    private String detail;
    @Enumerated(EnumType.STRING)
    private HandleStatus handleStatus = HandleStatus.UNHANDLED;
    private Instant handledAt;
    private String handledBy;
    private String handleRemark;
}

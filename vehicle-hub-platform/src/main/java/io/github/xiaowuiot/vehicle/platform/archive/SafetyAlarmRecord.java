package io.github.xiaowuiot.vehicle.platform.archive;

import io.github.xiaowuiot.vehicle.core.model.SafetyAlarm;
import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 终端上报的主动安全报警原始记录（ADAS / DSM / TPMS / BSD）。平台报警（含处置）由报警模块另行管理。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_safety_alarm")
public class SafetyAlarmRecord extends BaseEntity {

    private String terminalId;
    private Long vehicleId;
    private Long orgId;
    @Enumerated(EnumType.STRING)
    private SafetyAlarm.Category category;
    private int typeCode;
    private String typeName;
    @Column(name = "alarm_level")
    private int level;
    @Column(name = "alarm_status")
    private int status;
    private long alarmId;
    private String alarmKey;
    private int attachmentCount;
    private String dialect;
    private Double lng;
    private Double lat;
    private Double speed;
    /** 类型相关细节，JSON */
    private String details;
    private Instant occurredAt;
}

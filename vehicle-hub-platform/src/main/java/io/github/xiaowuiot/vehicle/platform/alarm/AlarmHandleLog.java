package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 处置记录：一条报警可以被处置多次（先确认、后处理），每次一条。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_alarm_handle")
public class AlarmHandleLog extends BaseEntity {

    private Long alarmId;
    @Enumerated(EnumType.STRING)
    private HandleStatus result;
    private String remark;
    private Long operatorId;
    private String operatorName;
    /** 同时下发 0x8203 时的指令记录 ID */
    private Long confirmCommandId;
    /** 没有下发 0x8203 的原因 */
    private String confirmNote;
    private Instant handledAt;
}

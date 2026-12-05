package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import io.github.xiaowuiot.vehicle.platform.common.LongSetConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.Set;

/**
 * 报警规则。参数是 {@link RuleParams} 的 JSON；orgIds / vehicleIds 都为空时对所属组织（含下级）的全部车辆生效。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_alarm_rule")
public class AlarmRule extends BaseEntity {

    private String name;
    private String ruleType;
    private String params;
    @Convert(converter = LongSetConverter.class)
    private Set<Long> orgIds = Set.of();
    @Convert(converter = LongSetConverter.class)
    private Set<Long> vehicleIds = Set.of();
    private String schedule;
    /** 报警级别，0 表示用报警类型的默认级别 */
    @Column(name = "alarm_level")
    private int level;
    private boolean enabled = true;
    private Long ownerOrgId;
    private String remark;
    private String createdBy;
}

package io.github.xiaowuiot.vehicle.ai.patrol;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 一次运维巡检的结果。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_ai_patrol_report")
public class PatrolReport extends BaseEntity {

    private Instant startedAt;
    private Instant finishedAt;
    /** OK / INFO / WARN / CRITICAL */
    private String severity;
    private int findingCount;
    /** 规则发现的问题 JSON */
    private String findings;
    /** 采集到的指标 JSON */
    private String metrics;
    /** 模型的归因和处置建议，没配模型为空 */
    private String analysis;
    private String model;
    /** 生成的待确认动作 ID，逗号分隔 */
    private String actionIds;
}

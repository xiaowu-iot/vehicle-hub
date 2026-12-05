package io.github.xiaowuiot.vehicle.ai.assist.report;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 安全日报（全平台）。facts 是平台算好的数字（JSON），content 是模型写成的文字（没配模型时是模板文字）。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_ai_daily_report")
public class DailyReport extends BaseEntity {

    /** yyyy-MM-dd，按平台时区 */
    private String reportDay;
    private String facts;
    private String content;
    private String model;
    private Instant generatedAt;
}

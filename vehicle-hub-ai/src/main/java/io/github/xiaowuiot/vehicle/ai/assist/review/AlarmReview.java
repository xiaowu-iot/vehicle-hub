package io.github.xiaowuiot.vehicle.ai.assist.review;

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
 * 主动安全报警的 AI 复核结果，按报警标识号一条。只是标记，不改平台的报警记录。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_ai_alarm_review")
public class AlarmReview extends BaseEntity {

    public enum Status {
        DONE,
        /** 调用模型失败或输出不合格 */
        FAILED,
        /** 没有图片附件、没配看图模型等 */
        SKIPPED
    }

    public enum Verdict {
        /** 真报 */
        REAL,
        /** 误报 */
        FALSE_ALARM,
        /** 图片看不出来 */
        UNCERTAIN
    }

    private String alarmKey;
    private String alarmNo;
    private Long safetyAlarmId;
    private String terminalId;
    private Long vehicleId;
    private Long orgId;
    private String plateNo;
    private String category;
    private String typeName;
    @Column(name = "alarm_level")
    private int level;
    private int imageCount;
    @Enumerated(EnumType.STRING)
    private Status status;
    @Enumerated(EnumType.STRING)
    private Verdict verdict;
    private Double confidence;
    private String reason;
    private String model;
    private String error;
    private boolean autoMarked;
    private Instant occurredAt;
    private Instant reviewedAt;
}

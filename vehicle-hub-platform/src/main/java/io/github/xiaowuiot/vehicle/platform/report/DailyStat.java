package io.github.xiaowuiot.vehicle.platform.report;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 车辆日统计：每车每天一行（业务时区的自然日）。由 {@link DailyStatService} 每天凌晨汇总前一天，可补算。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_daily_stat")
public class DailyStat extends BaseEntity {

    /** yyyy-MM-dd */
    private String statDate;
    private Long vehicleId;
    private Long orgId;
    private String plateNo;
    private double mileageKm;
    private long driveSeconds;
    private long onlineSeconds;
    private double maxSpeed;
    private double avgSpeed;
    private int pointCount;
    private int stopCount;
    private long stopSeconds;
    private int alarmCount;
    /** 各类报警次数 JSON */
    private String alarmCounts;
    private Instant firstAt;
    private Instant lastAt;
}

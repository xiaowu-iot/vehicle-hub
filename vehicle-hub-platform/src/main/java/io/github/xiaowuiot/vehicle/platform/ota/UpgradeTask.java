package io.github.xiaowuiot.vehicle.platform.ota;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 升级任务：一个升级包下发到一批车辆，按并发数分批发。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_ota_task")
public class UpgradeTask extends BaseEntity {

    public enum Status {RUNNING, COMPLETED, CANCELLED}

    private String name;
    private Long packageId;
    @Enumerated(EnumType.STRING)
    private Status status;
    private int concurrency;
    private int total;
    private int succeeded;
    private int failed;
    private Long ownerOrgId;
    private String createdBy;
    private Instant startedAt;
    private Instant finishedAt;
}

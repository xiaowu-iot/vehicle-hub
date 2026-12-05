package io.github.xiaowuiot.vehicle.platform.device;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 审核模式下未登记终端的注册申请。同一终端反复注册只更新次数和最后时间。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_pending_registration")
public class PendingRegistration extends BaseEntity {

    public enum Status {PENDING, APPROVED, REJECTED}

    private String terminalId;
    private String protocolVersion;
    private int provinceId;
    private int cityId;
    private String makerId;
    private String model;
    private String deviceNo;
    private int plateColor;
    private String plateNo;
    private String remoteAddress;
    private int attempts = 1;
    private Instant lastAttemptAt;
    @Enumerated(EnumType.STRING)
    private Status status = Status.PENDING;
    private String handledBy;
    private Instant handledAt;
}

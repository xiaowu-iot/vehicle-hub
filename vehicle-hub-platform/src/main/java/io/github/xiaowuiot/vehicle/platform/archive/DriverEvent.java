package io.github.xiaowuiot.vehicle.platform.archive;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 0x0702 驾驶员插拔卡记录。按从业资格证号对到驾驶员档案（driverId）。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_driver_event")
public class DriverEvent extends BaseEntity {

    private String terminalId;
    private Long vehicleId;
    private Long orgId;
    private Long driverId;
    /** 1 插卡（上班） 2 拔卡（下班） */
    private int cardState;
    private int readResult;
    private String driverName;
    private String certificateNo;
    private String issuer;
    private String validUntil;
    private String idCardNo;
    private Instant eventTime;
    private Instant occurredAt;
}

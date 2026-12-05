package io.github.xiaowuiot.vehicle.platform.device;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

@Getter
@Setter
@Entity
@Table(name = "vh_sim_card")
public class SimCard extends BaseEntity {

    public enum Status {INACTIVE, ACTIVE, SUSPENDED, CANCELLED}

    private String iccid;
    /** 卡号 */
    private String msisdn;
    /** 运营商 */
    private String carrier;
    private String planName;
    @Enumerated(EnumType.STRING)
    private Status status = Status.ACTIVE;
    private Instant activatedAt;
    private Instant expiresAt;
    private Long orgId;
    private String remark;
}

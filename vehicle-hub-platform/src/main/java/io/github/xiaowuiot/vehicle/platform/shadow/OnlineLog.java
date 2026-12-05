package io.github.xiaowuiot.vehicle.platform.shadow;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 上下线记录。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_online_log")
public class OnlineLog extends BaseEntity {

    private String terminalId;
    private Long vehicleId;
    private Long orgId;
    private boolean online;
    private String reason;
    private String protocol;
    private String remoteAddress;
    private Instant occurredAt;
}

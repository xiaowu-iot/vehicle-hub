package io.github.xiaowuiot.vehicle.platform.archive;

import io.github.xiaowuiot.vehicle.core.device.Protocol;
import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * GB/T 32960 / HJ 1239 数据包（按信息类型解析后的 JSON）。量大，默认保留 30 天。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_energy_record")
public class EnergyRecord extends BaseEntity {

    private String terminalId;
    private Long vehicleId;
    private Long orgId;
    @Enumerated(EnumType.STRING)
    private Protocol protocol;
    private String vin;
    private int command;
    private String data;
    private Instant collectedAt;
    private Instant occurredAt;
}

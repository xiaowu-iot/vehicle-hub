package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * 车辆自己的限速（km/h）。超速规则勾了「优先用车辆限速」时，有这条记录的车辆按它判断。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_vehicle_speed_limit")
public class VehicleSpeedLimit extends BaseEntity {

    private Long vehicleId;
    private int speedLimit;
}

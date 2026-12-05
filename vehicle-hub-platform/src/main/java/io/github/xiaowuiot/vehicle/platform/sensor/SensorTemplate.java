package io.github.xiaowuiot.vehicle.platform.sensor;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * 传感器模板：一组 {@link SensorField}（JSON 存在 {@code fields} 列），按终端型号绑定。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_sensor_template")
public class SensorTemplate extends BaseEntity {

    private String name;
    private String fields;
    private String remark;
}

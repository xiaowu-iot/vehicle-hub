package io.github.xiaowuiot.vehicle.platform.setting;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "vh_setting")
public class Setting extends BaseEntity {

    private String settingKey;
    private String settingValue;
}

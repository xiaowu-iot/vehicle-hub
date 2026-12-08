package io.github.xiaowuiot.vehicle.integration.gb28181;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * 一个国标编码序号：组织、车辆、通道第一次报给上级时分配，之后不变。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_gb_cascade_code")
public class GbCascadeCode extends BaseEntity {

    /** 序号空间：NODE / CHANNEL */
    private String seq;
    /** ORG / VEHICLE / CHANNEL */
    private String kind;
    private String refKey;
    private int serial;
}

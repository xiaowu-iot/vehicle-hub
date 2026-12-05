package io.github.xiaowuiot.vehicle.platform.driver;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * 驾驶员档案。终端上报的插卡记录（0x0702）按从业资格证号对到档案。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_driver")
public class Driver extends BaseEntity {

    private String name;
    private String phone;
    private String idCardNo;
    /** 驾驶证号 */
    private String licenseNo;
    /** 准驾车型：A1、B2…… */
    private String licenseClass;
    /** 驾驶证有效期 yyyy-MM-dd */
    private String licenseExpiry;
    /** 从业资格证号 */
    private String certificateNo;
    private Long orgId;
    private String remark;
}

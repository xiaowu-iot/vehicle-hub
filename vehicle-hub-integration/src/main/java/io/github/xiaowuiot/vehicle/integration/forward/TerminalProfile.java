package io.github.xiaowuiot.vehicle.integration.forward;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * 终端最近一次 0x0100 注册上报的信息。代替终端向上游注册、809 上传车辆注册信息（0x1201）时要用。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_forward_terminal_profile")
public class TerminalProfile extends BaseEntity {

    private String terminalId;
    /** 2011 / 2013 / 2019 */
    private int protocolVersion;
    private int provinceId;
    private int cityId;
    private String makerId;
    private String model;
    private String deviceNo;
    private int plateColor;
    private String plateNo;
}

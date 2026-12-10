package io.github.xiaowuiot.vehicle.platform.device;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * 终端型号：同一型号的终端共用协议版本、主动安全方言、视频通道数、传感器模板。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_terminal_model")
public class TerminalModel extends BaseEntity {

    private String maker;
    private String model;
    /** 2011 / 2013 / 2019 */
    private String protocolVersion;
    /** 主动安全地方标准：SU 苏标、GD 粤标、ZJ 浙标…… */
    private String safetyDialect;
    /** 视频通道数，0 表示没配。配了 {@link #videoChannelList} 时等于列表长度 */
    private int videoChannels;
    /** 视频通道列表，如 {@code 1,2,3,5:ptz}；为空时按 {@link #videoChannels} 取 1~N */
    private String videoChannelList;
    private Long sensorTemplateId;
    private String remark;
}

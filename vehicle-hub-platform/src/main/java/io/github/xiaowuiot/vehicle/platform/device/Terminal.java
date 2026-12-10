package io.github.xiaowuiot.vehicle.platform.device;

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
 * 终端档案。{@code terminalId} 是终端号（808 手机号 / 32960 VIN），和 core 里的叫法一致；主键是 {@code id}。
 * <p>
 * 一辆车可以绑多台终端（定位终端 + 新能源 T-Box），其中一台是主终端，按车辆找终端时用它。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_terminal")
public class Terminal extends BaseEntity {

    private String terminalId;
    @Enumerated(EnumType.STRING)
    private Protocol protocol = Protocol.JT808;
    private String protocolVersion;
    /** 主动安全地方标准：SU 苏标、GD 粤标……；为空按终端型号，型号也没配时按报文自动识别 */
    private String safetyDialect;
    /** 注册信息里的终端 ID（厂商编号） */
    private String deviceNo;
    private String makerId;
    private String imei;
    private String firmwareVersion;
    private Long modelId;
    /** 视频通道数（1078 音视频终端）；为空按终端型号，0 表示没有视频。配了 {@link #videoChannelList} 时等于列表长度 */
    private Integer videoChannels;
    /** 视频通道列表，如 {@code 1,2,3,5:ptz}（格式见 VideoChannel）；为空时按 {@link #videoChannels} 取 1~N */
    private String videoChannelList;
    private Long simCardId;
    private String authCode;
    @Enumerated(EnumType.STRING)
    private DeviceStatus status = DeviceStatus.ACTIVE;
    /** 没绑车时按它做数据权限；绑车后以车辆的组织为准 */
    private Long orgId;
    private Long vehicleId;
    private boolean primaryTerminal;
    private Instant registeredAt;
    private String remark;
}

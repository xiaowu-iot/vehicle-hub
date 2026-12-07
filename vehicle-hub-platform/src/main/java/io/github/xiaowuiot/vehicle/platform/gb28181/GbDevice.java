package io.github.xiaowuiot.vehicle.platform.gb28181;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import io.github.xiaowuiot.vehicle.platform.device.DeviceStatus;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 国标设备。{@code deviceId} 是 20 位国标编码，也是它在会话、事件里的终端号。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_gb_device")
public class GbDevice extends BaseEntity {

    private String deviceId;
    private String name;
    /** 注册密码，为空用默认密码 */
    private String password;
    @Enumerated(EnumType.STRING)
    private DeviceStatus status = DeviceStatus.ACTIVE;
    private Long orgId;
    private String manufacturer;
    private String model;
    private String firmware;
    /** 信令传输 UDP / TCP，最近一次注册时的 */
    private String transport;
    /** 按注册信息判断的标准版本 2016 / 2022 */
    private String gbVersion;
    private String remoteAddress;
    private String userAgent;
    private int channelCount;
    private Instant registeredAt;
    private Instant lastOnlineAt;
    private Instant lastOfflineAt;
    private String remark;
}

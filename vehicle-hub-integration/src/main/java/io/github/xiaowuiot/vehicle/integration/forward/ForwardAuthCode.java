package io.github.xiaowuiot.vehicle.integration.forward;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * 上游平台给某台终端分配的鉴权码。必须持久化：平台重启后直接鉴权，不用每次重新注册（很多上游对重复注册有限制）。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_forward_auth")
public class ForwardAuthCode extends BaseEntity {

    private Long targetId;
    private String terminalId;
    private String authCode;
}

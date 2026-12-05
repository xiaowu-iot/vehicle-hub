package io.github.xiaowuiot.vehicle.integration.jt809;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * 下级平台台账（本平台作为上级时）：按接入码识别，口令和加密参数加密存库。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_jt809_subordinate")
public class Jt809Subordinate extends BaseEntity {

    private String name;
    private long accessCode;
    private long userId;
    private String password;
    private String standard = "2011";
    private String protocolVersion = "1.2.15";
    private boolean encrypt;
    private String cryptoKeys;
    /** 逗号分隔的 IP 或 IPv4 CIDR，空表示不限 */
    private String ipWhitelist;
    /** 下级登录时报的从链路地址在内网时，用这个地址代替 */
    private String downLinkHost;
    private boolean enabled = true;
    private String remark;
}

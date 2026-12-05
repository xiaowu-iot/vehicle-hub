package io.github.xiaowuiot.vehicle.integration.jt809;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * 作为下级平台向上级上报的一条 809 链路。口令和加密参数（M1 / IA1 / IC1）加密存库。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_jt809_link")
public class Jt809LinkConfig extends BaseEntity {

    private String name;
    private String upperHost;
    private int upperPort;
    private long userId;
    private String password;
    private long accessCode;
    /** 2011 / 2019 */
    private String standard = "2011";
    /** 数据头里的协议版本号，如 1.2.15 */
    private String protocolVersion = "1.2.15";
    private boolean encrypt;
    /** 加密后的 "M1,IA1,IC1" */
    private String cryptoKeys;
    private String downLinkIp;
    private int downLinkPort = 7812;
    private String downLinkBind;
    private int linkTestSeconds = 60;
    /** 0x1201 车辆注册信息里的平台唯一编码 */
    private String platformId;
    private String scopeType;
    private String scopeIds;
    private boolean enabled = true;
    private String remark;
}

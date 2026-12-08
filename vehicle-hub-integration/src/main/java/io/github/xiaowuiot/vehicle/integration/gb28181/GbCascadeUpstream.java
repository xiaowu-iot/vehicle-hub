package io.github.xiaowuiot.vehicle.integration.gb28181;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * 一个上级国标平台：本平台以下级平台的身份向它注册，把范围内车辆的 1078 视频通道作为国标通道报上去。注册密码加密存库。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_gb_cascade_upstream")
public class GbCascadeUpstream extends BaseEntity {

    private String name;
    private String serverId;
    /** 为空时取上级编码前 10 位 */
    private String serverDomain;
    private String serverHost;
    private int serverPort = 5060;
    /** UDP / TCP */
    private String transport = "UDP";
    private String localId;
    private String password;
    private int expires = 3600;
    private int keepaliveInterval = 60;
    private int keepaliveMaxMisses = 3;
    private String scopeType;
    private String scopeIds;
    /** TREE 组织树 / FLAT 平铺 */
    private String catalogMode = "TREE";
    /** 为空时取本平台编码前 10 位 */
    private String codePrefix;
    private String groupType = "215";
    private String orgType = "216";
    private String channelType = "131";
    private int catalogPerPacket = 8;
    private String rootName;
    private boolean subStream = true;
    private boolean enabled = true;
    private String remark;
}

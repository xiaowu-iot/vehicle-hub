package io.github.xiaowuiot.vehicle.integration.forward;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * 808 转发目标：一个上游 808 平台。范围内每台在线终端，平台都代替它向上游建一条连接。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_forward_target")
public class ForwardTarget extends BaseEntity {

    private String name;
    private String host;
    private int port;
    /** {@link ForwardVersion} 的名字。 */
    private String protocolVersion = ForwardVersion.FOLLOW.name();
    private String scopeType;
    private String scopeIds;
    private boolean includeUnregistered;
    private int heartbeatSeconds = 30;
    /** 上游断线期间每台车最多缓存几个位置，恢复后用 0x0704 补传。 */
    private int cacheLimit = 2000;
    private boolean enabled = true;
    private String remark;
}

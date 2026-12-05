package io.github.xiaowuiot.vehicle.platform.audit;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "vh_login_log")
public class LoginLog extends BaseEntity {

    private Long userId;
    private String username;
    private boolean success;
    private String reason;
    private String ip;
    private String userAgent;
}

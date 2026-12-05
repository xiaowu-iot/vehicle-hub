package io.github.xiaowuiot.vehicle.integration.push;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * 推送订阅：事件类型 × 车辆范围 × 过滤条件 → 目标，外加字段模板。
 * 过滤条件和模板以 JSON 存库，启动和配置变更时编译成 {@link SubscriptionIndex}。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_push_subscription")
public class PushSubscription extends BaseEntity {

    private String name;
    private Long targetId;
    /** 事件类型编码，逗号分隔。 */
    private String eventTypes;
    private String scopeType;
    private String scopeIds;
    private boolean includeUnregistered;
    /** {@code List<FilterCondition>} 的 JSON。 */
    private String filters;
    /** {@link PushTemplate} 的 JSON，空表示标准报文。 */
    private String template;
    private boolean enabled = true;
    private String remark;
}

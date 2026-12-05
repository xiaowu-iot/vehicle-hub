package io.github.xiaowuiot.vehicle.integration;

import io.github.xiaowuiot.vehicle.core.common.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 平台互联错误码，40xxx 段：400xx 推送，401xx 808 转发，402xx 809。
 */
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum IntegrationError implements ErrorCode {

    NAME_EXISTS(40001, "名称已存在", 409),
    INVALID_CONFIG(40002, "配置不正确", 400),
    SCOPE_FORBIDDEN(40003, "所选车辆范围超出了你的数据权限", 403),
    TARGET_NOT_FOUND(40004, "推送目标不存在", 404),
    OUTBOUND_DENIED(40005, "目标地址不允许连接", 400),

    FORWARD_GATEWAY_MISSING(40101, "本节点没有接入角色，无法向终端下发指令", 503),

    JT809_LINK_OFFLINE(40201, "809 主链路未登录，消息发不出去", 409),
    JT809_EVENT_STATE(40202, "这条 809 事件不能这样处理", 409),
    JT809_UPPER_DISABLED(40203, "809 上级平台角色未启用（vh.integration.jt809.upper.enabled）", 503),
    JT809_MOCK_DISABLED(40204, "模拟上级平台未启用（vh.integration.jt809.mock-upper.enabled）", 503),
    JT809_SUBORDINATE_OFFLINE(40205, "下级平台不在线或从链路未建立", 409);

    private final int code;
    private final String message;
    private final int httpStatus;
}

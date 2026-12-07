package io.github.xiaowuiot.vehicle.platform.common;

import io.github.xiaowuiot.vehicle.core.common.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 平台业务错误码（20xxx）。
 */
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum PlatformError implements ErrorCode {

    // 认证 200xx
    BAD_CREDENTIALS(20001, "用户名或密码错误", 401),
    ACCOUNT_LOCKED(20002, "密码错误次数过多，账号已临时锁定", 423),
    ACCOUNT_DISABLED(20003, "账号已停用", 403),
    REFRESH_TOKEN_INVALID(20004, "登录已失效，请重新登录", 401),
    OLD_PASSWORD_MISMATCH(20005, "原密码不正确", 400),
    IP_THROTTLED(20006, "登录失败次数过多，请稍后再试", 429),

    // 组织 / 用户 201xx
    ORG_HAS_CHILDREN(20101, "组织下还有下级组织", 409),
    ORG_IN_USE(20102, "组织下还有用户、车辆或终端", 409),
    ORG_MOVE_INTO_SELF(20103, "不能把组织移到自己或下级组织下面", 400),
    USERNAME_EXISTS(20104, "用户名已存在", 409),
    ROLE_BUILTIN(20105, "内置角色不能删除", 409),
    ROLE_CODE_EXISTS(20106, "角色编码已存在", 409),
    CANNOT_MODIFY_SELF(20107, "不能停用或删除自己的账号", 409),

    // 台账 202xx
    TERMINAL_EXISTS(20201, "终端号已存在", 409),
    PLATE_EXISTS(20202, "车牌号已存在", 409),
    VIN_EXISTS(20203, "车架号已存在", 409),
    SIM_EXISTS(20204, "SIM 卡已存在", 409),
    MODEL_EXISTS(20205, "终端型号已存在", 409),
    TERMINAL_BOUND(20206, "终端已绑定车辆，请先解绑", 409),
    IN_USE(20207, "数据正在被使用，不能删除", 409),
    REGISTRATION_HANDLED(20208, "该注册申请已处理", 409),
    IMPORT_INVALID(20209, "导入文件格式不正确", 400),
    SENSOR_TEMPLATE_INVALID(20210, "传感器模板定义不正确", 400),
    GB_DEVICE_EXISTS(20211, "国标设备编码已存在", 409),

    // 轨迹 / 指令 203xx
    TRACK_SPAN_TOO_LARGE(20301, "查询时间跨度过大", 400),
    COMMAND_UNAVAILABLE(20302, "指令下发服务不可用（未启用接入角色）", 503),
    VEHICLE_NOT_BOUND(20303, "车辆没有绑定终端", 409),
    FILE_MISSING(20304, "文件不存在或已被清理", 404),

    // 报警 / 规则 / 围栏 204xx
    RULE_INVALID(20401, "报警规则参数不正确", 400),
    FENCE_INVALID(20402, "围栏图形不正确", 400),
    FENCE_IN_USE(20403, "围栏正在被报警规则引用", 409),
    ALARM_NOT_TERMINAL(20404, "只有终端报警位产生的报警才能下发人工确认", 400),

    // 通知 205xx
    NOTIFY_CHANNEL_INVALID(20501, "通知渠道配置不正确", 400),
    NOTIFY_SEND_FAILED(20502, "通知发送失败", 502),
    NOTIFY_CHANNEL_IN_USE(20503, "通知渠道正在被通知策略使用", 409),

    // 远程升级 206xx
    OTA_PACKAGE_TOO_LARGE(20601, "升级包超过大小上限", 413),
    OTA_DIGEST_MISMATCH(20602, "升级包摘要不一致，文件可能损坏", 400),
    OTA_TASK_FINISHED(20603, "升级任务已结束", 409),
    OTA_PACKAGE_IN_USE(20604, "升级包正在被升级任务使用", 409),

    // 开放接口 207xx
    OPEN_TOKEN_MISSING(20701, "缺少开放接口令牌", 401),
    OPEN_TOKEN_INVALID(20702, "开放接口令牌无效或已停用", 401),
    OPEN_TOKEN_EXPIRED(20703, "开放接口令牌已过期", 401),
    OPEN_IP_DENIED(20704, "请求来源不在令牌的 IP 白名单内", 403),
    OPEN_RATE_LIMITED(20705, "请求过于频繁，超过令牌限流", 429),
    OPEN_SCOPE_DENIED(20706, "令牌没有下发指令的权限", 403),
    VIDEO_FORWARD_UNAVAILABLE(20707, "视频转发不可用（本节点没有启用媒体角色）", 503),

    // 报表 208xx
    REPORT_SPAN_TOO_LARGE(20801, "报表查询时间跨度过大", 400);

    private final int code;
    private final String message;
    private final int httpStatus;
}

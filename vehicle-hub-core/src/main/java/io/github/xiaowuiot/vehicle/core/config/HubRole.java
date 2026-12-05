package io.github.xiaowuiot.vehicle.core.config;

/**
 * 进程角色。同一个 jar 按 {@code vh.roles} 启用不同角色，默认全部启用（单机模式）。
 */
public enum HubRole {
    /** 终端接入：808、主动安全附件、32960 / HJ 1239 */
    ACCESS,
    /** 1078 媒体：收流、转封装、分发、对讲 */
    MEDIA,
    /** Web 平台：后台接口、WebSocket、规则判断、存储 */
    PLATFORM,
    /** 平台互联：数据推送、808 转发、809、开放接口 */
    INTEGRATION
}

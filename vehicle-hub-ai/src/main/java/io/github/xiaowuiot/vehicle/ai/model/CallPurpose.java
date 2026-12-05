package io.github.xiaowuiot.vehicle.ai.model;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 一次模型调用是干什么的：决定用哪个模型档案，也写进调用日志便于按用途统计花费。
 */
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum CallPurpose {

    AGENT("平台助手", ModelRole.CHAT),
    EXPLAIN("报文解读", ModelRole.CHAT),
    DIAGNOSE("接入诊断", ModelRole.CHAT),
    REVIEW("报警复核", ModelRole.VISION),
    REPORT("安全日报", ModelRole.CHAT),
    PUSH_ASSIST("推送配置助手", ModelRole.CHAT),
    POST_QUERY("809 查岗起草", ModelRole.CHAT),
    PATROL("运维值守", ModelRole.CHAT),
    SCREEN_BRIEFING("大屏播报", ModelRole.CHAT),
    ALARM_ADVICE("报警处置建议", ModelRole.CHAT),
    TEST("连通测试", ModelRole.CHAT);

    private final String label;

    /** 当前语言的用途名称。 */
    public String label() {
        return Messages.getOrDefault("ai.purpose." + name(), label);
    }
    private final ModelRole role;
}

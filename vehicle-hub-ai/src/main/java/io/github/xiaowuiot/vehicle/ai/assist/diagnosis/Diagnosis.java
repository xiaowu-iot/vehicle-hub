package io.github.xiaowuiot.vehicle.ai.assist.diagnosis;

import java.util.List;

/**
 * 规则诊断的结论。
 *
 * @param conclusion 一句话结论（取最严重的发现）
 */
public record Diagnosis(Kind kind, List<Finding> findings, String conclusion) {

    public Diagnosis {
        findings = List.copyOf(findings);
    }

    public enum Kind {
        /** 全面检查 */
        AUTO,
        /** 为什么不在线 */
        OFFLINE,
        /** 为什么鉴权失败 */
        AUTH,
        /** 为什么定位漂移 */
        DRIFT
    }

    public enum Severity {INFO, WARN, ERROR}

    /**
     * 一条发现。
     *
     * @param code       规则编号，前端可据此链接到对应的处理页面
     * @param evidence   依据（报文、时间、次数），让人能复核结论
     * @param suggestion 处理建议
     */
    public record Finding(String code, Severity severity, String title, String evidence, String suggestion) {
    }
}

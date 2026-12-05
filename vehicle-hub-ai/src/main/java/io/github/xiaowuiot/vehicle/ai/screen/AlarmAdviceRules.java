package io.github.xiaowuiot.vehicle.ai.screen;

import io.github.xiaowuiot.vehicle.ai.assist.review.AlarmReview;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.platform.alarm.HandleStatus;

import java.util.ArrayList;
import java.util.List;

/**
 * 没有模型（或模型输出不合格）时的报警处置建议，也是模型建议的安全护栏（纯函数）。
 * <ul>
 *   <li>紧急、严重：确认报警，立即联系驾驶员并下发语音提醒，必要时调视频</li>
 *   <li>一般：确认报警，下发语音提醒</li>
 *   <li>提示：记录后关注即可</li>
 *   <li>AI 复核高置信度判为误报、且不是紧急的：建议标记误报</li>
 * </ul>
 */
public final class AlarmAdviceRules {

    /** 复核结论达到这个置信度才据此建议标记误报 */
    static final double FALSE_ALARM_CONFIDENCE = 0.8;
    /** 给驾驶员的语音提醒最长字数（终端屏幕和 TTS 都不适合太长） */
    static final int MAX_DRIVER_MESSAGE = 40;

    public enum Risk {LOW, MEDIUM, HIGH}

    /**
     * @param level         平台报警级别：1 提示 2 一般 3 严重 4 紧急
     * @param active        报警是否还没结束
     * @param recentCount   同一辆车最近 24 小时的报警数（含这条）
     * @param reviewVerdict AI 复核结论，没有为空
     */
    public record Facts(String plateNo, String typeName, int level, boolean active, Double speed, int recentCount,
                        AlarmReview.Verdict reviewVerdict, Double reviewConfidence) {
    }

    public record Advice(Risk risk, HandleStatus result, String summary, List<String> steps, String remark,
                         String driverMessage) {
    }

    private AlarmAdviceRules() {
    }

    public static Advice advise(Facts f) {
        String type = f.typeName() == null ? Messages.get("ai.advice.unknownType") : f.typeName();
        if (f.reviewVerdict() == AlarmReview.Verdict.FALSE_ALARM && f.reviewConfidence() != null
                && f.reviewConfidence() >= FALSE_ALARM_CONFIDENCE && f.level() < 4) {
            return new Advice(Risk.LOW, HandleStatus.FALSE_ALARM,
                    Messages.get("ai.advice.rule.falseAlarm.summary", type, percent(f.reviewConfidence())),
                    List.of(Messages.get("ai.advice.rule.step.checkMedia")),
                    Messages.get("ai.advice.rule.falseAlarm.remark", percent(f.reviewConfidence())), null);
        }
        List<String> steps = new ArrayList<>();
        Risk risk;
        HandleStatus result;
        String driverMessage = null;
        if (f.level() >= 3) {
            risk = Risk.HIGH;
            result = HandleStatus.CONFIRMED;
            steps.add(Messages.get("ai.advice.rule.step.call"));
            steps.add(Messages.get("ai.advice.rule.step.voice"));
            steps.add(Messages.get("ai.advice.rule.step.video"));
            driverMessage = Messages.get("ai.advice.rule.driver.urgent", type);
        } else if (f.level() == 2) {
            risk = Risk.MEDIUM;
            result = HandleStatus.CONFIRMED;
            steps.add(Messages.get("ai.advice.rule.step.voice"));
            steps.add(Messages.get("ai.advice.rule.step.watch"));
            driverMessage = Messages.get("ai.advice.rule.driver.normal", type);
        } else {
            risk = Risk.LOW;
            result = HandleStatus.RESOLVED;
            steps.add(Messages.get("ai.advice.rule.step.watch"));
        }
        if (f.recentCount() >= 3) {
            steps.add(Messages.get("ai.advice.rule.step.frequent", f.recentCount()));
            if (risk == Risk.LOW) {
                risk = Risk.MEDIUM;
            }
        }
        String summary = Messages.get(f.active() ? "ai.advice.rule.summary.active" : "ai.advice.rule.summary.ended",
                f.plateNo() == null ? "-" : f.plateNo(), type, Messages.get("ai.advice.risk." + risk.name()));
        String remark = Messages.get("ai.advice.rule.remark." + result.name(), type);
        return new Advice(risk, result, summary, steps, remark, driverMessage);
    }

    /**
     * 模型建议的护栏：紧急报警不允许建议忽略或误报（改成确认），提醒文字过长截断。
     */
    public static Advice guard(Advice a, int level) {
        HandleStatus result = a.result();
        Risk risk = a.risk();
        if (level >= 4 && (result == HandleStatus.FALSE_ALARM || result == HandleStatus.IGNORED)) {
            result = HandleStatus.CONFIRMED;
            risk = Risk.HIGH;
        }
        String msg = a.driverMessage() == null || a.driverMessage().isBlank() ? null : a.driverMessage().strip();
        if (msg != null && msg.length() > MAX_DRIVER_MESSAGE) {
            msg = msg.substring(0, MAX_DRIVER_MESSAGE);
        }
        return new Advice(risk, result, a.summary(), a.steps(), a.remark(), msg);
    }

    private static String percent(double v) {
        return String.valueOf(Math.round(v * 100));
    }
}

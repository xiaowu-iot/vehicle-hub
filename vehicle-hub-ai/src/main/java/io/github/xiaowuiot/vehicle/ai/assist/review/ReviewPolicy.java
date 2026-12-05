package io.github.xiaowuiot.vehicle.ai.assist.review;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.AiProperties;

/**
 * 复核后要不要自动标记为误报（纯函数）。保守优先：
 * <ul>
 *   <li>默认不开启</li>
 *   <li>只处理「误报」且置信度达到阈值的</li>
 *   <li>紧急级别永不自动处理：主动安全报警级别达到配置值，或对应的平台报警是 4 级（紧急）</li>
 * </ul>
 *
 * @param emergencySafetyLevel 主动安全报警级别达到这个值视为紧急（终端上报 1 一级 2 二级）
 */
public record ReviewPolicy(boolean autoMarkFalseAlarm, double minConfidence, int emergencySafetyLevel) {

    /** 平台报警级别：1 提示 2 一般 3 严重 4 紧急。 */
    public static final int PLATFORM_EMERGENCY = 4;

    public static ReviewPolicy of(AiProperties.Review cfg) {
        return new ReviewPolicy(cfg.isAutoMarkFalseAlarm(), cfg.getAutoMarkMinConfidence(), cfg.getEmergencySafetyLevel());
    }

    public record Decision(boolean autoMark, String reason) {
    }

    /**
     * @param safetyLevel   主动安全报警级别，没有为 0
     * @param platformLevel 对应的平台报警级别，找不到为空
     */
    public Decision decide(AlarmReview.Verdict verdict, double confidence, int safetyLevel, Integer platformLevel) {
        if (!autoMarkFalseAlarm) {
            return new Decision(false, Messages.get("ai.review.policy.off"));
        }
        if (verdict != AlarmReview.Verdict.FALSE_ALARM) {
            return new Decision(false, Messages.get("ai.review.policy.notFalse"));
        }
        if (platformLevel != null && platformLevel >= PLATFORM_EMERGENCY || emergencySafetyLevel > 0 && safetyLevel >= emergencySafetyLevel) {
            return new Decision(false, Messages.get("ai.review.policy.urgent"));
        }
        if (confidence < minConfidence) {
            return new Decision(false, Messages.get("ai.review.policy.lowConfidence").formatted(confidence, minConfidence));
        }
        return new Decision(true, Messages.get("ai.review.policy.auto"));
    }
}

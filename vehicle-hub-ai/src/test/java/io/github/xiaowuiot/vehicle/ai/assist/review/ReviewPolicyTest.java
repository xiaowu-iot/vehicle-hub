package io.github.xiaowuiot.vehicle.ai.assist.review;

import org.junit.jupiter.api.Test;

import static io.github.xiaowuiot.vehicle.ai.assist.review.AlarmReview.Verdict.FALSE_ALARM;
import static io.github.xiaowuiot.vehicle.ai.assist.review.AlarmReview.Verdict.REAL;
import static io.github.xiaowuiot.vehicle.ai.assist.review.AlarmReview.Verdict.UNCERTAIN;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 自动标记的边界：只标高置信度误报，紧急级别永不自动处理。
 */
class ReviewPolicyTest {

    private final ReviewPolicy policy = new ReviewPolicy(true, 0.9, 2);

    @Test
    void marksHighConfidenceFalseAlarm() {
        assertThat(policy.decide(FALSE_ALARM, 0.95, 1, null).autoMark()).isTrue();
        assertThat(policy.decide(FALSE_ALARM, 0.9, 1, 2).autoMark()).as("阈值是闭区间").isTrue();
    }

    @Test
    void neverMarksEmergency() {
        assertThat(policy.decide(FALSE_ALARM, 0.99, 2, null).autoMark()).as("二级主动安全报警视为紧急").isFalse();
        assertThat(policy.decide(FALSE_ALARM, 0.99, 1, ReviewPolicy.PLATFORM_EMERGENCY).autoMark())
                .as("对应的平台报警是紧急级别").isFalse();
        assertThat(policy.decide(FALSE_ALARM, 0.99, 2, null).reason()).contains("紧急");
    }

    @Test
    void doesNotMarkLowConfidenceOrOtherVerdicts() {
        assertThat(policy.decide(FALSE_ALARM, 0.89, 1, null).autoMark()).isFalse();
        assertThat(policy.decide(REAL, 0.99, 1, null).autoMark()).isFalse();
        assertThat(policy.decide(UNCERTAIN, 0.99, 1, null).autoMark()).isFalse();
    }

    @Test
    void disabledByDefault() {
        assertThat(new ReviewPolicy(false, 0.5, 2).decide(FALSE_ALARM, 1.0, 0, null).autoMark()).isFalse();
    }

    @Test
    void verdictParsingIsLenient() {
        assertThat(AlarmReviewService.verdict("false_alarm")).isEqualTo(FALSE_ALARM);
        assertThat(AlarmReviewService.verdict("REAL")).isEqualTo(REAL);
        assertThat(AlarmReviewService.verdict("不知道")).isEqualTo(UNCERTAIN);
        assertThat(AlarmReviewService.mediaType("a.JPG")).isEqualTo("image/jpeg");
        assertThat(AlarmReviewService.mediaType("a.mp4")).isNull();
    }
}

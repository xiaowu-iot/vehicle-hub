package io.github.xiaowuiot.vehicle.ai.screen;

import io.github.xiaowuiot.vehicle.ai.assist.review.AlarmReview;
import io.github.xiaowuiot.vehicle.platform.alarm.AlarmService;
import io.github.xiaowuiot.vehicle.platform.alarm.HandleStatus;
import io.github.xiaowuiot.vehicle.platform.monitor.MonitorService;
import io.github.xiaowuiot.vehicle.platform.screen.ScreenService;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 大屏 AI 的规则部分：没有模型时的处置建议和播报、模型建议的护栏、模型输出的解析。
 */
class ScreenAiRulesTest {

    private static AlarmAdviceRules.Facts facts(int level, AlarmReview.Verdict verdict, Double confidence, int recent) {
        return new AlarmAdviceRules.Facts("粤B12345", "疲劳驾驶", level, true, 60.0, recent, verdict, confidence);
    }

    @Test
    void urgentAlarmsAreConfirmedWithDriverReminder() {
        var a = AlarmAdviceRules.advise(facts(4, null, null, 1));
        assertThat(a.risk()).isEqualTo(AlarmAdviceRules.Risk.HIGH);
        assertThat(a.result()).isEqualTo(HandleStatus.CONFIRMED);
        assertThat(a.driverMessage()).contains("疲劳驾驶");
        assertThat(a.steps()).hasSizeGreaterThanOrEqualTo(3);
        assertThat(a.summary()).contains("粤B12345");
    }

    @Test
    void promptLevelIsJustNoted() {
        var a = AlarmAdviceRules.advise(facts(1, null, null, 1));
        assertThat(a.risk()).isEqualTo(AlarmAdviceRules.Risk.LOW);
        assertThat(a.result()).isEqualTo(HandleStatus.RESOLVED);
        assertThat(a.driverMessage()).isNull();
    }

    @Test
    void frequentAlarmsRaiseRisk() {
        var a = AlarmAdviceRules.advise(facts(1, null, null, 5));
        assertThat(a.risk()).isEqualTo(AlarmAdviceRules.Risk.MEDIUM);
        assertThat(a.steps()).anyMatch(s -> s.contains("5"));
    }

    @Test
    void confidentFalseAlarmReviewSuggestsFalseAlarmExceptUrgent() {
        assertThat(AlarmAdviceRules.advise(facts(2, AlarmReview.Verdict.FALSE_ALARM, 0.9, 1)).result())
                .isEqualTo(HandleStatus.FALSE_ALARM);
        assertThat(AlarmAdviceRules.advise(facts(2, AlarmReview.Verdict.FALSE_ALARM, 0.6, 1)).result())
                .as("置信度不够不据此判误报").isEqualTo(HandleStatus.CONFIRMED);
        assertThat(AlarmAdviceRules.advise(facts(4, AlarmReview.Verdict.FALSE_ALARM, 0.99, 1)).result())
                .as("紧急报警不判误报").isEqualTo(HandleStatus.CONFIRMED);
    }

    @Test
    void guardForbidsIgnoringUrgentAlarmsAndTrimsMessage() {
        var fromModel = new AlarmAdviceRules.Advice(AlarmAdviceRules.Risk.LOW, HandleStatus.IGNORED, "s", List.of(),
                "r", "很长的提醒".repeat(20));
        var g = AlarmAdviceRules.guard(fromModel, 4);
        assertThat(g.result()).isEqualTo(HandleStatus.CONFIRMED);
        assertThat(g.risk()).isEqualTo(AlarmAdviceRules.Risk.HIGH);
        assertThat(g.driverMessage()).hasSize(AlarmAdviceRules.MAX_DRIVER_MESSAGE);
        assertThat(AlarmAdviceRules.guard(fromModel, 2).result()).as("非紧急照模型的").isEqualTo(HandleStatus.IGNORED);
    }

    @Test
    void parsesModelAdviceAndRejectsInvalid() {
        JsonMapper json = JsonMapper.builder().build();
        var ok = ScreenAiService.parseAdvice(json.readTree("""
                {"risk":"high","result":"CONFIRMED","summary":"疲劳驾驶持续中","steps":["电话联系","语音提醒"],
                 "remark":"已确认","driverMessage":""}"""));
        assertThat(ok).hasValueSatisfying(a -> {
            assertThat(a.risk()).isEqualTo(AlarmAdviceRules.Risk.HIGH);
            assertThat(a.steps()).containsExactly("电话联系", "语音提醒");
            assertThat(a.driverMessage()).as("空字符串当作不提醒").isNull();
        });
        assertThat(ScreenAiService.parseAdvice(json.readTree("""
                {"risk":"HIGH","result":"UNHANDLED","summary":"x","remark":"y"}"""))).isEmpty();
        assertThat(ScreenAiService.parseAdvice(json.readTree("""
                {"risk":"WHATEVER","result":"CONFIRMED","summary":"x","remark":"y"}"""))).isEmpty();
        assertThat(ScreenAiService.parseAdvice(json.readTree("""
                {"risk":"LOW","result":"RESOLVED","summary":"","remark":"y"}"""))).isEmpty();
    }

    @Test
    void templateBriefingMentionsNumbersAndSeriousAlarms() {
        var stats = new ScreenService.ScreenStats(new MonitorService.Summary(30, 24, 6, 18, 6, 2, 0),
                new ScreenService.Today(1234.5, 3600, 20, 12, 3, 4, 66.7, 5, 2, null),
                List.of(), List.of(new AlarmService.StatItem("SPEEDING", "超速", 7)), new long[24], List.of(),
                Instant.now());
        AlarmService.AlarmView serious = new AlarmService.AlarmView(1, "13800000001", 1L, 1L, "粤B12345", null,
                "FATIGUE", "疲劳驾驶", 4, "紧急", true, Instant.now(), null, 0, null, null, null, null, null, null,
                null, 1, null, null, null, null, HandleStatus.UNHANDLED, null, null, null);
        String text = ScreenAiService.template(stats, List.of(serious), LocalTime.of(9, 30));
        assertThat(text).contains("09:30", "30", "24", "80.0", "1234.5", "12", "超速", "粤B12345疲劳驾驶");

        var calm = new ScreenService.ScreenStats(new MonitorService.Summary(2, 2, 0, 1, 1, 0, 0),
                new ScreenService.Today(0, 0, 0, 0, 0, 0, 100, 0, 0, null), List.of(), List.of(), new long[24],
                List.of(), Instant.now());
        assertThat(ScreenAiService.template(calm, List.of(), LocalTime.NOON)).contains("暂无报警", "平稳");
    }

    @Test
    void cleanStripsMarkdown() {
        assertThat(ScreenAiService.clean("## 播报\n- 在线 20 辆\n**注意**超速")).isEqualTo("播报 在线 20 辆 注意超速");
    }
}

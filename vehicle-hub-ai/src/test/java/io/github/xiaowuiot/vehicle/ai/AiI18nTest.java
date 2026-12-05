package io.github.xiaowuiot.vehicle.ai;

import io.github.xiaowuiot.vehicle.ai.agent.AgentPrompts;
import io.github.xiaowuiot.vehicle.ai.agent.SchemaValidator;
import io.github.xiaowuiot.vehicle.ai.agent.Schemas;
import io.github.xiaowuiot.vehicle.ai.assist.review.ReviewPolicy;
import io.github.xiaowuiot.vehicle.ai.model.CallPurpose;
import io.github.xiaowuiot.vehicle.ai.model.ChatRequest;
import io.github.xiaowuiot.vehicle.ai.model.Prompts;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;
import tools.jackson.databind.json.JsonMapper;

import java.util.Locale;

import static io.github.xiaowuiot.vehicle.ai.assist.review.AlarmReview.Verdict.FALSE_ALARM;
import static org.assertj.core.api.Assertions.assertThat;

/** AI 模块的错误、工具文案和提示词语言指令跟随语言：请求里按 Accept-Language，定时任务按平台默认语言。 */
class AiI18nTest {

    private final JsonMapper json = JsonMapper.builder().build();

    @AfterEach
    void reset() {
        LocaleContextHolder.resetLocaleContext();
        Messages.setDefaultLocale(Messages.CHINESE);
    }

    @Test
    void errorMessagesAreEnglishWhenRequested() {
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        assertThat(new BizException(AiError.MODEL_BUSY).getMessage()).isEqualTo("The model is busy; try again later");
        assertThat(BizException.i18n(AiError.ACTION_STATE, "ai.action.state", "DONE").getMessage())
                .isEqualTo("The action is DONE and can no longer be handled");
        LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);
        assertThat(new BizException(AiError.MODEL_BUSY).getMessage()).isEqualTo("模型繁忙，请稍后再试");
    }

    @Test
    void toolArgumentProblemsAreEnglishWhenRequested() {
        var schema = Schemas.object().string("text", "文本", 5).integer("channel", "通道", 1, 64).require("text").build();
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        assertThat(SchemaValidator.validate(schema, json.readTree("{\"channel\":99}")))
                .containsExactlyInAnyOrder("Missing argument text", "Argument channel must not be greater than 64");
    }

    @Test
    void reviewDecisionReasonsAreLocalized() {
        ReviewPolicy policy = new ReviewPolicy(true, 0.9, 2);
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        assertThat(policy.decide(FALSE_ALARM, 0.99, 2, null).reason()).contains("Urgent");
        LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);
        assertThat(policy.decide(FALSE_ALARM, 0.99, 2, null).reason()).contains("紧急");
    }

    @Test
    void promptCarriesALanguageDirectiveForTheRequestLanguage() {
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        assertThat(Prompts.withLanguage("你是助手")).startsWith("你是助手").contains("Respond in English");
        assertThat(ChatRequest.simple(CallPurpose.EXPLAIN, "sys", "hi", false).system()).endsWith(Prompts.language(Locale.ENGLISH));
        assertThat(AgentPrompts.system()).startsWith(AgentPrompts.SYSTEM).contains("Respond in English");
        LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);
        assertThat(AgentPrompts.system()).contains("用简体中文回答").doesNotContain("Respond in English");
    }

    @Test
    void scheduledJobsUseThePlatformDefaultLanguage() {
        // 没有请求语言：日报、运维值守这类定时任务按 vh.locale
        assertThat(Prompts.language()).contains("用简体中文回答");
        Messages.setDefaultLocale(Locale.ENGLISH);
        assertThat(Prompts.language()).contains("Respond in English");
        assertThat(Prompts.withLanguage("x")).endsWith(Prompts.language(Locale.ENGLISH));
    }

    @Test
    void purposeLabelsAreLocalized() {
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        assertThat(CallPurpose.PATROL.label()).isEqualTo("Ops watch");
        LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);
        assertThat(CallPurpose.PATROL.label()).isEqualTo("运维值守");
    }
}

package io.github.xiaowuiot.vehicle.ai.assist.postquery;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.AiError;
import io.github.xiaowuiot.vehicle.ai.AiGate;
import io.github.xiaowuiot.vehicle.ai.AiProperties;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolResult;
import io.github.xiaowuiot.vehicle.ai.agent.ToolSource;
import io.github.xiaowuiot.vehicle.ai.agent.action.ActionService;
import io.github.xiaowuiot.vehicle.ai.agent.action.ActionView;
import io.github.xiaowuiot.vehicle.ai.model.CallPurpose;
import io.github.xiaowuiot.vehicle.ai.model.ChatRequest;
import io.github.xiaowuiot.vehicle.ai.model.ModelGateway;
import io.github.xiaowuiot.vehicle.ai.model.ModelRole;
import io.github.xiaowuiot.vehicle.ai.tool.AnswerPostQueryTool;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809Event;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809EventKind;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809EventStore;
import io.github.xiaowuiot.vehicle.platform.setting.SettingKey;
import io.github.xiaowuiot.vehicle.platform.setting.SettingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.node.JsonNodeFactory;

import java.time.Clock;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Optional;

/**
 * 809 查岗助手：上级平台查岗后，起草回答并生成待确认动作，值班员在界面上确认（可改）后经互联模块回答。
 * 查岗考核的是有没有人值守，所以只起草、绝不自动回答。没配模型时不起草，值班员照常在 809 页面手工回答。
 */
@Slf4j
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class PostQueryAssistant {

    static final String REF_PREFIX = "jt809:post-query:";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final String SYSTEM = """
            你在协助车辆监控平台的值班员回答上级监管平台的「查岗」。查岗通常要求回答值班人员信息、平台名称，
            或者一道简单的问题（比如算术题、常识题），用来确认平台有人值守。
            请根据查岗内容起草一句简短、得体的回答，只输出回答正文，不要解释。
            需要值班员姓名、电话等你不知道的信息时，用「【请填写值班员姓名】」这样的占位符，不要编造。
            """;

    private final AiGate gate;
    private final AiProperties props;
    private final ModelGateway gateway;
    private final ActionService actions;
    private final AnswerPostQueryTool tool;
    private final ObjectProvider<Jt809EventStore> events;
    private final SettingService settings;
    private final ZoneId zone;
    private final Clock clock;

    /** 定期看有没有新的查岗。 */
    @Scheduled(fixedDelayString = "${vh.ai.post-query.poll-interval:PT15S}", initialDelay = 20_000)
    public void poll() {
        Jt809EventStore store = events.getIfAvailable();
        if (!gate.enabled() || !props.getPostQuery().isEnabled() || store == null || !tool.available()
                || !gateway.available(ModelRole.CHAT)) {
            return;
        }
        PageResult<Jt809EventStore.View> page = store.search(Jt809Event.Role.LOWER, null, Jt809EventKind.POST_QUERY,
                Jt809Event.Status.PENDING, 1, 20);
        for (Jt809EventStore.View v : page.items()) {
            if (actions.existsByRef(REF_PREFIX + v.id())) {
                continue;
            }
            try {
                draft(v.id(), ToolContext.system(ToolSource.ASSIST));
            } catch (BizException e) {
                log.warn("起草 809 查岗 {} 的回答失败：{}", v.id(), e.getMessage());
            }
        }
    }

    /** 值班员手动要求起草（或重新起草）。 */
    public ActionView draftNow(long eventId) {
        if (events.getIfAvailable() == null || !tool.available()) {
            throw BizException.i18n(AiError.INTEGRATION_UNAVAILABLE, "ai.postQuery.lowerOff");
        }
        if (!gateway.available(ModelRole.CHAT)) {
            throw BizException.i18n(AiError.MODEL_NOT_CONFIGURED, "ai.model.chatMissingShort");
        }
        Optional<ActionView> open = actions.openByRef(REF_PREFIX + eventId);
        return open.orElseGet(() -> draft(eventId, ToolContext.current(ToolSource.ASSIST, null, true)));
    }

    private ActionView draft(long eventId, ToolContext ctx) {
        Jt809Event ev = tool.pendingQuery(eventId);
        String answer = gateway.call(ChatRequest.simple(CallPurpose.POST_QUERY, SYSTEM,
                "平台名称：%s\n当前时间：%s（%s）\n查岗内容：%s".formatted(settings.get(SettingKey.PLATFORM_NAME),
                        TIME.format(clock.instant().atZone(zone)), zone.getId(), ev.getContent()), false), null).text().strip();
        if (answer.isEmpty()) {
            throw BizException.i18n(AiError.MODEL_OUTPUT_INVALID, "ai.postQuery.noAnswer");
        }
        if (answer.length() > 500) {
            answer = answer.substring(0, 500);
        }
        ToolResult result = tool.invoke(JsonNodeFactory.instance.objectNode().put("eventId", eventId).put("answer", answer), ctx);
        if (!(result instanceof ToolResult.Proposal p)) {
            throw new BizException(AiError.TOOL_ARGUMENTS_INVALID, result instanceof ToolResult.Error e ? e.message() : Messages.get("ai.postQuery.draftFailed"));
        }
        ActionView action = actions.create(tool, p, ctx, REF_PREFIX + eventId);
        log.info("809 查岗 {} 已起草回答，待值班员确认（动作 #{}）", eventId, action.id());
        return action;
    }
}

package io.github.xiaowuiot.vehicle.ai.tool;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.agent.ActionOutcome;
import io.github.xiaowuiot.vehicle.ai.agent.ConfirmableTool;
import io.github.xiaowuiot.vehicle.ai.agent.Schemas;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolResult;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.integration.IntegrationError;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809Event;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809EventKind;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809EventStore;
import io.github.xiaowuiot.vehicle.integration.jt809.lower.Jt809LowerService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.util.Set;

/**
 * 写工具：回答上级平台的 809 查岗。查岗考核的就是有没有人值守，所以回答必须由值班员确认后才发出，确认时可以改回答。
 */
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class AnswerPostQueryTool implements ConfirmableTool {

    public static final String NAME = "answer_post_query";
    static final int MAX_ANSWER = 500;

    private static final JsonNode SCHEMA = Schemas.object()
            .integer("eventId", "查岗事件 ID", 1, Long.MAX_VALUE)
            .string("answer", "回答内容", MAX_ANSWER)
            .require("eventId", "answer")
            .build();

    private final ObjectProvider<Jt809EventStore> events;
    private final ObjectProvider<Jt809LowerService> lower;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String description() {
        return "回答上级平台的 809 查岗。只生成待确认动作，值班员确认（可修改回答）后才发给上级。";
    }

    @Override
    public JsonNode inputSchema() {
        return SCHEMA;
    }

    @Override
    public String permission() {
        return "jt809:manage";
    }

    @Override
    public boolean available() {
        return events.getIfAvailable() != null && lower.getIfAvailable() != null;
    }

    @Override
    public Set<String> editableFields() {
        return Set.of("answer");
    }

    @Override
    public ToolResult invoke(JsonNode args, ToolContext ctx) {
        long eventId = args.get("eventId").asLong();
        Jt809Event ev = pendingQuery(eventId);
        String answer = args.get("answer").asString().strip();
        return new ToolResult.Proposal(Messages.get("ai.tool.postQuery.title", abbreviate(answer, 60)), Messages.get("ai.tool.postQuery.detail", ev.getContent()),
                JsonNodeFactory.instance.objectNode().put("eventId", eventId).put("question", ev.getContent())
                        .put("answer", answer));
    }

    @Override
    public ActionOutcome perform(JsonNode payload, ToolContext ctx) {
        long eventId = payload.path("eventId").asLong();
        String answer = payload.path("answer").asString("").strip();
        if (answer.isEmpty() || answer.length() > MAX_ANSWER) {
            throw BizException.badRequest(Messages.get("ai.tool.postQuery.answerRange", String.valueOf(MAX_ANSWER)));
        }
        pendingQuery(eventId);
        lower.getObject().answerPostQuery(eventId, answer, ctx.username());
        return ActionOutcome.ok(Messages.get("ai.tool.postQuery.done"), null);
    }

    /** 过了时限也允许回答（迟答好过不答），已回答过的不再重复。 */
    public Jt809Event pendingQuery(long eventId) {
        Jt809Event ev = events.getObject().get(eventId);
        if (ev.getRole() != Jt809Event.Role.LOWER || ev.getKind() != Jt809EventKind.POST_QUERY
                || ev.getStatus() == Jt809Event.Status.ANSWERED) {
            throw BizException.i18n(IntegrationError.JT809_EVENT_STATE, "jt809.event.notPostQuery");
        }
        return ev;
    }

    private static String abbreviate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}

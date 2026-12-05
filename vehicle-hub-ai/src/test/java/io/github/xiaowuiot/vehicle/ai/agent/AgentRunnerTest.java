package io.github.xiaowuiot.vehicle.ai.agent;

import io.github.xiaowuiot.vehicle.ai.AiProperties;
import io.github.xiaowuiot.vehicle.ai.AiError;
import io.github.xiaowuiot.vehicle.ai.model.ChatMessage;
import io.github.xiaowuiot.vehicle.ai.model.ChatRequest;
import io.github.xiaowuiot.vehicle.ai.model.ChatResponse;
import io.github.xiaowuiot.vehicle.ai.model.StopReason;
import io.github.xiaowuiot.vehicle.ai.model.TokenUsage;
import io.github.xiaowuiot.vehicle.ai.model.ToolCall;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.JsonNodeFactory;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Agent 循环：用假的模型和假的工具执行器，不连任何外部服务。
 */
class AgentRunnerTest {

    private final ToolContext ctx = new ToolContext(ToolSource.AGENT, 1L, "admin", 9L, true);

    private static ChatResponse toolCall(String id, String name) {
        return new ChatResponse("", List.of(new ToolCall(id, name, JsonNodeFactory.instance.objectNode(), null)),
                StopReason.TOOL_CALLS, new TokenUsage(100, 10), "fake", null);
    }

    private static ChatResponse answer(String text) {
        return new ChatResponse(text, List.of(), StopReason.END, new TokenUsage(120, 20), "fake", null);
    }

    private static AiProperties.Agent config(int maxSteps, long budget) {
        AiProperties.Agent a = new AiProperties.Agent();
        a.setMaxSteps(maxSteps);
        a.setTokenBudget(budget);
        return a;
    }

    private static AgentRunner.Task task() {
        return new AgentRunner.Task("系统", List.of(), ChatMessage.User.text("在线多少辆"), List.of(),
                new ToolContext(ToolSource.AGENT, 1L, "admin", 9L, true));
    }

    @Test
    void toolLoopThenFinalAnswer() {
        Deque<ChatResponse> script = new ArrayDeque<>(List.of(toolCall("c1", "online_stats"), answer("在线 12 辆")));
        List<ChatRequest> requests = new ArrayList<>();
        List<String> executed = new ArrayList<>();
        AgentRunner runner = new AgentRunner((req, l) -> {
            requests.add(req);
            return script.pop();
        }, (call, c) -> {
            executed.add(call.name());
            return new Invocation(call.name(), Invocation.Outcome.DATA, "{\"online\":12}", "在线 12", null, null, 3);
        }, config(8, 100_000), Clock.systemUTC());
        List<AgentEvent> events = new ArrayList<>();

        AgentOutcome out = runner.run(task(), events::add);

        assertThat(out.stop()).isEqualTo(AgentOutcome.Stop.FINISHED);
        assertThat(out.text()).isEqualTo("在线 12 辆");
        assertThat(out.steps()).isEqualTo(2);
        assertThat(out.usage()).isEqualTo(new TokenUsage(220, 30));
        assertThat(executed).containsExactly("online_stats");
        // 第二次请求带上了助手的工具调用和工具结果
        assertThat(requests.get(1).messages()).hasSize(3);
        assertThat(requests.get(1).messages().get(2)).isInstanceOfSatisfying(ChatMessage.ToolResult.class,
                r -> assertThat(r.content()).isEqualTo("{\"online\":12}"));
        assertThat(out.produced()).hasSize(3);
        assertThat(events).extracting(AgentEvent::name).containsExactly("tool_call", "tool_result", "final");
    }

    @Test
    void stopsAtMaxSteps() {
        List<String> executed = new ArrayList<>();
        AgentRunner runner = new AgentRunner((req, l) -> toolCall("c" + req.messages().size(), "search_vehicles"),
                (call, c) -> {
                    executed.add(call.id());
                    return new Invocation(call.name(), Invocation.Outcome.DATA, "[]", "0 辆", null, null, 1);
                }, config(3, 1_000_000), Clock.systemUTC());
        List<AgentEvent> events = new ArrayList<>();

        AgentOutcome out = runner.run(task(), events::add);

        assertThat(out.stop()).isEqualTo(AgentOutcome.Stop.STEP_LIMIT);
        assertThat(out.steps()).isEqualTo(3);
        assertThat(executed).hasSize(3);
        assertThat(out.text()).contains("3 步");
        // 历史以一条说明收尾，下一轮不会从半截工具调用开始
        assertThat(out.produced().getLast()).isInstanceOf(ChatMessage.Assistant.class);
        assertThat(events.getLast()).isInstanceOfSatisfying(AgentEvent.Finished.class,
                f -> assertThat(f.stop()).isEqualTo("STEP_LIMIT"));
    }

    @Test
    void stopsWhenTokenBudgetExceeded() {
        AgentRunner runner = new AgentRunner((req, l) -> toolCall("c", "online_stats"),
                (call, c) -> new Invocation(call.name(), Invocation.Outcome.DATA, "{}", "", null, null, 1),
                config(10, 150), Clock.systemUTC());
        AgentOutcome out = runner.run(task(), e -> {
        });
        assertThat(out.stop()).isEqualTo(AgentOutcome.Stop.TOKEN_BUDGET);
        assertThat(out.steps()).isEqualTo(2);
    }

    @Test
    void toolErrorsGoBackToModel() {
        Deque<ChatResponse> script = new ArrayDeque<>(List.of(toolCall("c1", "get_vehicle_status"), answer("没有权限查这辆车")));
        List<ChatRequest> requests = new ArrayList<>();
        AgentRunner runner = new AgentRunner((req, l) -> {
            requests.add(req);
            return script.pop();
        }, (call, c) -> new Invocation(call.name(), Invocation.Outcome.ERROR, "错误：没有这台终端的数据权限", "没有权限",
                null, null, 1), config(8, 100_000), Clock.systemUTC());
        AgentOutcome out = runner.run(task(), e -> {
        });
        assertThat(out.stop()).isEqualTo(AgentOutcome.Stop.FINISHED);
        assertThat(requests.get(1).messages().get(2)).isInstanceOfSatisfying(ChatMessage.ToolResult.class,
                r -> assertThat(r.error()).isTrue());
    }

    @Test
    void truncatedToolCallsAreNotExecuted() {
        List<String> executed = new ArrayList<>();
        AgentRunner runner = new AgentRunner((req, l) -> new ChatResponse("", List.of(new ToolCall("c1", "send_text",
                JsonNodeFactory.instance.objectNode(), null)), StopReason.MAX_TOKENS, TokenUsage.ZERO, "fake", null),
                (call, c) -> {
                    executed.add(call.name());
                    return null;
                }, config(8, 100_000), Clock.systemUTC());
        AgentOutcome out = runner.run(task(), e -> {
        });
        assertThat(out.stop()).isEqualTo(AgentOutcome.Stop.TRUNCATED);
        assertThat(executed).isEmpty();
    }

    @Test
    void modelFailureEndsTurnWithError() {
        Function<ChatRequest, ChatResponse> fail = r -> {
            throw new BizException(AiError.MODEL_TIMEOUT);
        };
        AgentRunner runner = new AgentRunner((req, l) -> fail.apply(req), (call, c) -> null, config(8, 100_000),
                Clock.systemUTC());
        List<AgentEvent> events = new ArrayList<>();
        AgentOutcome out = runner.run(task(), events::add);
        assertThat(out.stop()).isEqualTo(AgentOutcome.Stop.FAILED);
        assertThat(out.errorCode()).isEqualTo(AiError.MODEL_TIMEOUT.code());
        assertThat(events).singleElement().isInstanceOf(AgentEvent.Failed.class);
    }

    @Test
    void textDeltasAreForwarded() {
        AgentRunner runner = new AgentRunner((req, l) -> {
            l.onTextDelta("在线");
            l.onTextDelta(" 12 辆");
            return answer("在线 12 辆");
        }, (call, c) -> null, config(8, 100_000), Clock.systemUTC());
        List<AgentEvent> events = new ArrayList<>();
        runner.run(task(), events::add);
        assertThat(events).filteredOn(e -> e instanceof AgentEvent.TextDelta).hasSize(2);
        assertThat(ctx.allowWrite()).isTrue();
    }
}

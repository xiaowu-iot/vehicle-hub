package io.github.xiaowuiot.vehicle.ai.agent;

import io.github.xiaowuiot.vehicle.ai.agent.action.ActionView;
import tools.jackson.databind.JsonNode;

/**
 * Agent 运行过程中推给前端的事件（SSE 的 event 名见 {@link #name()}），让用户看到「思考过程」：调了什么工具、得到什么、最终回答。
 */
public sealed interface AgentEvent {

    String name();

    /** 会话已建立。 */
    record Started(long conversationId, String title) implements AgentEvent {
        public String name() {
            return "start";
        }
    }

    /** 模型输出的文字增量。 */
    record TextDelta(int step, String text) implements AgentEvent {
        public String name() {
            return "delta";
        }
    }

    record ToolStarted(int step, String callId, String tool, JsonNode arguments) implements AgentEvent {
        public String name() {
            return "tool_call";
        }
    }

    /**
     * @param outcome DATA / ACTION / ERROR
     * @param action  生成的待确认动作（outcome=ACTION 时）
     */
    record ToolFinished(int step, String callId, String tool, String outcome, String summary, ActionView action,
                        long durationMs) implements AgentEvent {
        public String name() {
            return "tool_result";
        }
    }

    /**
     * @param stop 结束原因，见 {@link AgentOutcome.Stop}
     */
    record Finished(String stop, String text, int steps, int inputTokens, int outputTokens) implements AgentEvent {
        public String name() {
            return "final";
        }
    }

    record Failed(int code, String message) implements AgentEvent {
        public String name() {
            return "error";
        }
    }
}

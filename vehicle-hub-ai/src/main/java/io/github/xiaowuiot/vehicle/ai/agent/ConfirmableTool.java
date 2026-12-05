package io.github.xiaowuiot.vehicle.ai.agent;

import tools.jackson.databind.JsonNode;

import java.util.Set;

/**
 * 写工具：{@link #invoke} 校验参数后返回 {@link ToolResult.Proposal}，由框架存成待确认动作；
 * 用户确认、并且再次通过权限检查后，框架才调用 {@link #perform}。
 */
public interface ConfirmableTool extends AgentTool {

    @Override
    default boolean readOnly() {
        return false;
    }

    /**
     * 确认后执行，在确认人的身份下运行。
     *
     * @param payload 生成动作时的参数，可能被确认人改过 {@link #editableFields()} 里的字段
     */
    ActionOutcome perform(JsonNode payload, ToolContext ctx);

    /** 确认时允许修改的字段（比如下发的文本、查岗的回答），默认都不能改。 */
    default Set<String> editableFields() {
        return Set.of();
    }
}

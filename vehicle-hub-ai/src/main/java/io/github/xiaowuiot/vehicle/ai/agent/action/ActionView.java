package io.github.xiaowuiot.vehicle.ai.agent.action;

import io.github.xiaowuiot.vehicle.ai.agent.ToolSource;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.Set;

/**
 * 待确认动作的接口视图。
 *
 * @param payload        执行参数（确认前可以看清楚到底要做什么）
 * @param editableFields 确认时允许修改的字段
 * @param result         执行结果（成功时是数据，失败时是原因）
 */
public record ActionView(Long id, String tool, String title, String detail, JsonNode payload, Set<String> editableFields,
                         String permission, PendingAction.Status status, ToolSource source, Long userId, String username,
                         Long conversationId, String refKey, Instant expiresAt, String decidedBy, Instant decidedAt,
                         Boolean success, JsonNode result, Instant createdAt) {
}

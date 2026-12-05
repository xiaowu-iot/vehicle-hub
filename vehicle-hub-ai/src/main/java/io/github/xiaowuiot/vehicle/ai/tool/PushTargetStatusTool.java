package io.github.xiaowuiot.vehicle.ai.tool;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.agent.AgentTool;
import io.github.xiaowuiot.vehicle.ai.agent.Schemas;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.integration.push.PushDispatcher;
import io.github.xiaowuiot.vehicle.integration.push.PushTargetService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;

/**
 * 推送目标状态：是否在跑、熔断、积压、死信、成功失败数、最近的错误。依赖互联角色，没启用时工具不出现。
 */
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class PushTargetStatusTool implements AgentTool {

    private static final JsonNode SCHEMA = Schemas.object()
            .bool("onlyProblems", "只看有问题的目标（熔断、连续失败、有死信或积压）").build();

    private final ObjectProvider<PushTargetService> targets;

    public record TargetStatus(long id, String name, String type, boolean enabled, boolean running, String breaker,
                               int consecutiveFailures, int queued, long outboxPending, long deadLetters, long success,
                               long failure, double avgLatencyMs, String lastError, Instant lastErrorAt,
                               long subscriptions) {

        boolean problematic() {
            return enabled && (!running || "OPEN".equals(breaker) || "HALF_OPEN".equals(breaker) || consecutiveFailures > 0
                    || deadLetters > 0 || outboxPending > 0);
        }
    }

    @Override
    public String name() {
        return "push_target_status";
    }

    @Override
    public String description() {
        return "查看数据推送目标（Webhook / MQTT / Kafka）的运行状态：是否启用、熔断状态、连续失败次数、内存积压、待重发、死信、"
                + "累计成功失败数、平均耗时、最近的错误。";
    }

    @Override
    public JsonNode inputSchema() {
        return SCHEMA;
    }

    @Override
    public boolean readOnly() {
        return true;
    }

    @Override
    public String permission() {
        return "push:view";
    }

    @Override
    public boolean available() {
        return targets.getIfAvailable() != null;
    }

    @Override
    public ToolResult invoke(JsonNode args, ToolContext ctx) {
        boolean onlyProblems = args.path("onlyProblems").asBoolean(false);
        List<TargetStatus> list = targets.getObject().list().stream().map(t -> {
            PushDispatcher.Runtime rt = t.runtime();
            return new TargetStatus(t.id(), t.name(), t.type(), t.enabled(), rt != null && rt.running(),
                    rt == null || rt.breaker() == null ? null : rt.breaker().name(),
                    rt == null ? 0 : rt.consecutiveFailures(), rt == null ? 0 : rt.queued(),
                    rt == null ? 0 : rt.outboxPending(), rt == null ? 0 : rt.deadLetters(), rt == null ? 0 : rt.success(),
                    rt == null ? 0 : rt.failure(), rt == null ? 0 : rt.avgLatencyMs(), rt == null ? null : rt.lastError(),
                    rt == null ? null : rt.lastErrorAt(), t.subscriptions());
        }).filter(s -> !onlyProblems || s.problematic()).toList();
        long problems = list.stream().filter(TargetStatus::problematic).count();
        return ToolResult.data(list, Messages.get("ai.tool.pushStatus.summary").formatted(list.size(), problems));
    }
}

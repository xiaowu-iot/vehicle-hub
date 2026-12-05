package io.github.xiaowuiot.vehicle.integration.push;

import io.github.xiaowuiot.vehicle.integration.support.VehicleScope;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 推送中心接口的请求和返回体。
 */
public final class PushDtos {

    private PushDtos() {
    }

    /**
     * 新建 / 修改推送目标。
     *
     * @param config      目标配置，秘密字段传打码值或空表示不改
     * @param rateLimit   每秒最多投递几条，0 不限
     * @param maxAttempts 总投递次数上限，超过进死信
     */
    public record TargetForm(@NotBlank @Size(max = 64) String name, @NotNull PushTargetConfig config, Boolean enabled,
                             @Min(0) @Max(100_000) Integer rateLimit, @Min(1) @Max(100) Integer maxAttempts,
                             @Size(max = 255) String remark) {
    }

    /**
     * 推送目标（秘密字段已打码）及运行状态。
     */
    public record TargetView(Long id, String name, String type, PushTargetConfig config, boolean enabled, int rateLimit,
                             int maxAttempts, String remark, long subscriptions, Instant createdAt, Instant updatedAt,
                             PushDispatcher.Runtime runtime) {
    }

    /**
     * 测试连通的结果。
     *
     * @param latencyMs 实际投递耗时
     * @param detail    成功时是对端的响应概要，失败时是原因
     */
    public record TestResult(boolean success, long latencyMs, String detail, String messageId) {
    }

    /**
     * 新建 / 修改订阅。
     *
     * @param eventTypes 事件类型编码，见 {@code GET /api/v1/push/event-types}
     * @param scope      车辆范围
     * @param filters    过滤条件，多个之间是「并且」
     * @param template   字段模板，空表示标准报文
     */
    public record SubscriptionForm(@NotBlank @Size(max = 64) String name, @NotNull Long targetId,
                                   @NotEmpty Set<String> eventTypes, @NotNull VehicleScope scope,
                                   List<@Valid FilterCondition> filters, @Valid PushTemplate template, Boolean enabled,
                                   @Size(max = 255) String remark) {
    }

    public record SubscriptionView(Long id, String name, Long targetId, String targetName, Set<String> eventTypes,
                                   VehicleScope scope, List<FilterCondition> filters, PushTemplate template,
                                   boolean enabled, String remark, Instant createdAt, Instant updatedAt) {
    }

    /**
     * 预览：拿一条该类型的样例事件，按过滤条件和模板渲染。
     */
    public record PreviewRequest(@NotBlank String eventType, List<@Valid FilterCondition> filters,
                                 @Valid PushTemplate template) {
    }

    /**
     * @param matched  样例事件是否通过过滤条件
     * @param standard 标准报文
     * @param rendered 按模板渲染后实际会推送的报文
     */
    public record PreviewResult(boolean matched, Map<String, Object> standard, Map<String, Object> rendered) {
    }

    /**
     * 事件类型说明。
     *
     * @param code  订阅、报文里用的编码
     * @param label 中文名
     */
    public record EventTypeInfo(String code, String label, Map<String, Object> sampleData) {
    }

    /**
     * 按时间段重新投递死信（按进死信的时间）。
     */
    public record RedeliverRequest(Long targetId, @NotNull Instant from, @NotNull Instant to) {
    }

    public record RedeliverResult(int count) {
    }
}

package io.github.xiaowuiot.vehicle.integration.push;

import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.integration.push.PushDtos.EventTypeInfo;
import io.github.xiaowuiot.vehicle.integration.push.PushDtos.PreviewRequest;
import io.github.xiaowuiot.vehicle.integration.push.PushDtos.PreviewResult;
import io.github.xiaowuiot.vehicle.integration.push.PushDtos.RedeliverRequest;
import io.github.xiaowuiot.vehicle.integration.push.PushDtos.RedeliverResult;
import io.github.xiaowuiot.vehicle.integration.push.PushDtos.SubscriptionForm;
import io.github.xiaowuiot.vehicle.integration.push.PushDtos.SubscriptionView;
import io.github.xiaowuiot.vehicle.integration.push.PushDtos.TargetForm;
import io.github.xiaowuiot.vehicle.integration.push.PushDtos.TargetView;
import io.github.xiaowuiot.vehicle.integration.push.PushDtos.TestResult;
import io.github.xiaowuiot.vehicle.integration.push.outbox.OutboxStore;
import io.github.xiaowuiot.vehicle.integration.support.RecentErrors;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/**
 * 数据推送中心：目标、订阅、测试连通、预览、统计、死信。
 */
@Tag(name = "数据推送", description = "把车辆数据按订阅推送到 Webhook / MQTT / Kafka，后台配置、热更新")
@RestController
@RequestMapping("/api/v1/push")
@ConditionalOnHubRole(HubRole.INTEGRATION)
@RequiredArgsConstructor
public class PushController {

    private static final String VIEW = "hasAuthority('push:view')";
    private static final String MANAGE = "hasAuthority('push:manage')";

    private final PushTargetService targets;
    private final PushSubscriptionService subscriptions;

    // ======================= 目标 =======================

    @Operation(summary = "推送目标列表（含运行状态：积压、熔断、成功失败数、平均耗时）")
    @PreAuthorize(VIEW)
    @GetMapping("/targets")
    public ApiResponse<List<TargetView>> listTargets() {
        return ApiResponse.ok(targets.list());
    }

    @Operation(summary = "推送目标详情")
    @PreAuthorize(VIEW)
    @GetMapping("/targets/{id}")
    public ApiResponse<TargetView> getTarget(@PathVariable long id) {
        return ApiResponse.ok(targets.get(id));
    }

    @Operation(summary = "新建推送目标", description = "密码、密钥加密存库，之后接口只返回打码值")
    @PreAuthorize(MANAGE)
    @PostMapping("/targets")
    public ApiResponse<TargetView> createTarget(@Valid @RequestBody TargetForm form) {
        return ApiResponse.ok(targets.create(form));
    }

    @Operation(summary = "修改推送目标", description = "秘密字段传打码值或空表示不改")
    @PreAuthorize(MANAGE)
    @PutMapping("/targets/{id}")
    public ApiResponse<TargetView> updateTarget(@PathVariable long id, @Valid @RequestBody TargetForm form) {
        return ApiResponse.ok(targets.update(id, form));
    }

    @Operation(summary = "删除推送目标", description = "同时删除它的订阅、待重发消息和死信")
    @PreAuthorize(MANAGE)
    @DeleteMapping("/targets/{id}")
    public ApiResponse<Void> deleteTarget(@PathVariable long id) {
        targets.delete(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "启用推送目标")
    @PreAuthorize(MANAGE)
    @PostMapping("/targets/{id}/enable")
    public ApiResponse<TargetView> enableTarget(@PathVariable long id) {
        return ApiResponse.ok(targets.setEnabled(id, true));
    }

    @Operation(summary = "停用推送目标", description = "停用期间不再投递，已经在 outbox 里的消息保留，重新启用后接着送")
    @PreAuthorize(MANAGE)
    @PostMapping("/targets/{id}/disable")
    public ApiResponse<TargetView> disableTarget(@PathVariable long id) {
        return ApiResponse.ok(targets.setEnabled(id, false));
    }

    @Operation(summary = "测试连通（未保存的配置）", description = "真的发一条 type=test 的消息，返回结果和耗时；"
            + "baseId 填已有目标的 ID 时，打码的秘密字段用库里的值")
    @PreAuthorize(MANAGE)
    @PostMapping("/targets/test")
    public ApiResponse<TestResult> testConfig(@RequestBody PushTargetConfig config,
                                              @RequestParam(required = false) Long baseId) {
        return ApiResponse.ok(targets.test(config, baseId));
    }

    @Operation(summary = "测试连通（已保存的目标）")
    @PreAuthorize(MANAGE)
    @PostMapping("/targets/{id}/test")
    public ApiResponse<TestResult> testTarget(@PathVariable long id) {
        return ApiResponse.ok(targets.test(id));
    }

    @Operation(summary = "分钟统计", description = "成功、失败、死信、落库条数和平均耗时，按分钟聚合，保留 7 天；默认最近 1 小时")
    @PreAuthorize(VIEW)
    @GetMapping("/targets/{id}/stats")
    public ApiResponse<List<PushStatStore.Minute>> stats(
            @PathVariable long id,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return ApiResponse.ok(targets.minuteStats(id, from, to));
    }

    @Operation(summary = "最近失败明细", description = "内存里保留的最近若干次失败，新的在前")
    @PreAuthorize(VIEW)
    @GetMapping("/targets/{id}/failures")
    public ApiResponse<List<RecentErrors.Entry>> failures(@PathVariable long id) {
        return ApiResponse.ok(targets.recentFailures(id));
    }

    // ======================= 订阅 =======================

    @Operation(summary = "可订阅的事件类型及样例数据")
    @PreAuthorize(VIEW)
    @GetMapping("/event-types")
    public ApiResponse<List<EventTypeInfo>> eventTypes() {
        return ApiResponse.ok(subscriptions.eventTypes());
    }

    @Operation(summary = "订阅列表")
    @PreAuthorize(VIEW)
    @GetMapping("/subscriptions")
    public ApiResponse<List<SubscriptionView>> listSubscriptions(@RequestParam(required = false) Long targetId) {
        return ApiResponse.ok(subscriptions.list(targetId));
    }

    @Operation(summary = "订阅详情")
    @PreAuthorize(VIEW)
    @GetMapping("/subscriptions/{id}")
    public ApiResponse<SubscriptionView> getSubscription(@PathVariable long id) {
        return ApiResponse.ok(subscriptions.get(id));
    }

    @Operation(summary = "新建订阅", description = "保存后立即生效，不用重启")
    @PreAuthorize(MANAGE)
    @PostMapping("/subscriptions")
    public ApiResponse<SubscriptionView> createSubscription(@Valid @RequestBody SubscriptionForm form) {
        return ApiResponse.ok(subscriptions.create(form));
    }

    @Operation(summary = "修改订阅")
    @PreAuthorize(MANAGE)
    @PutMapping("/subscriptions/{id}")
    public ApiResponse<SubscriptionView> updateSubscription(@PathVariable long id,
                                                            @Valid @RequestBody SubscriptionForm form) {
        return ApiResponse.ok(subscriptions.update(id, form));
    }

    @Operation(summary = "删除订阅")
    @PreAuthorize(MANAGE)
    @DeleteMapping("/subscriptions/{id}")
    public ApiResponse<Void> deleteSubscription(@PathVariable long id) {
        subscriptions.delete(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "启用订阅")
    @PreAuthorize(MANAGE)
    @PostMapping("/subscriptions/{id}/enable")
    public ApiResponse<SubscriptionView> enableSubscription(@PathVariable long id) {
        return ApiResponse.ok(subscriptions.setEnabled(id, true));
    }

    @Operation(summary = "停用订阅")
    @PreAuthorize(MANAGE)
    @PostMapping("/subscriptions/{id}/disable")
    public ApiResponse<SubscriptionView> disableSubscription(@PathVariable long id) {
        return ApiResponse.ok(subscriptions.setEnabled(id, false));
    }

    @Operation(summary = "预览", description = "拿一条该类型的样例事件，按过滤条件和字段模板渲染，看实际会推出去什么")
    @PreAuthorize(VIEW)
    @PostMapping("/subscriptions/preview")
    public ApiResponse<PreviewResult> preview(@Valid @RequestBody PreviewRequest request) {
        return ApiResponse.ok(subscriptions.preview(request));
    }

    // ======================= 死信 =======================

    @Operation(summary = "死信查询", description = "按进死信的时间筛选，新的在前")
    @PreAuthorize(VIEW)
    @GetMapping("/dead-letters")
    public ApiResponse<PageResult<OutboxStore.DeadLetter>> deadLetters(
            @RequestParam(required = false) Long targetId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(targets.deadLetters(targetId, from, to, page, size));
    }

    @Operation(summary = "重新投递一条死信", description = "消息 ID 不变，接收方按 ID 幂等")
    @PreAuthorize(MANAGE)
    @PostMapping("/dead-letters/{id}/redeliver")
    public ApiResponse<Void> redeliver(@PathVariable long id) {
        targets.redeliver(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "按时间段重新投递死信")
    @PreAuthorize(MANAGE)
    @PostMapping("/dead-letters/redeliver")
    public ApiResponse<RedeliverResult> redeliverRange(@Valid @RequestBody RedeliverRequest request) {
        return ApiResponse.ok(new RedeliverResult(targets.redeliver(request)));
    }
}

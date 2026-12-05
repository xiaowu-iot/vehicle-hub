package io.github.xiaowuiot.vehicle.ai.model;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.AiError;
import io.github.xiaowuiot.vehicle.ai.AiGate;
import io.github.xiaowuiot.vehicle.ai.AiProperties;
import io.github.xiaowuiot.vehicle.ai.log.AiCallLog;
import io.github.xiaowuiot.vehicle.ai.log.AiLogRecorder;
import io.github.xiaowuiot.vehicle.ai.setting.ModelProfileService;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.security.AuthPrincipal;
import io.github.xiaowuiot.vehicle.platform.security.SecurityContexts;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * 模型调用的统一入口：开关检查 → 按用途选档案 → 并发上限 → 调用 → 记日志 → 错误转成业务异常。
 * 业务代码（辅助功能、Agent、巡检）都只经过这里，不直接碰 {@link ChatClient}。
 */
@Slf4j
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
public class ModelGateway {

    private final AiGate gate;
    private final ModelProfileService profiles;
    private final ChatClient client;
    private final AiLogRecorder logs;
    private final AiProperties props;
    private final Clock clock;
    /** 公平信号量：排队久的先拿到，避免日报这种大请求被一直插队 */
    private final Semaphore permits;

    public ModelGateway(AiGate gate, ModelProfileService profiles, ChatClient client, AiLogRecorder logs,
                        AiProperties props, Clock clock) {
        this.gate = gate;
        this.profiles = profiles;
        this.client = client;
        this.logs = logs;
        this.props = props;
        this.clock = clock;
        this.permits = new Semaphore(Math.max(1, props.getModel().getMaxConcurrency()), true);
    }

    /** 某个用途现在能不能调模型（开关打开并且配了档案）。 */
    public boolean available(ModelRole role) {
        return gate.enabled() && profiles.resolve(role).isPresent();
    }

    public Optional<ModelProfile> profile(ModelRole role) {
        return gate.enabled() ? profiles.resolve(role) : Optional.empty();
    }

    /** 绑定用途，给只认 {@link ChatCaller} 的地方（Agent 循环）用。 */
    public ChatCaller caller() {
        return this::call;
    }

    public ChatResponse call(ChatRequest request, StreamListener listener) {
        gate.requireEnabled();
        ModelProfile profile = profiles.resolve(request.purpose().role()).orElseThrow(() -> new BizException(
                AiError.MODEL_NOT_CONFIGURED, Messages.get("ai.model.chatMissingJoin", Messages.get("ai.model.role." + request.purpose().role().name()))
                ));
        return call(profile, request, listener);
    }

    /** 指定档案调用（连通测试用）。 */
    public ChatResponse call(ModelProfile profile, ChatRequest request, StreamListener listener) {
        gate.requireEnabled();
        acquire();
        long start = System.nanoTime();
        try {
            ChatResponse resp = client.chat(profile, request, listener);
            record(profile, request, listener != null, start, resp.usage(), null);
            if (resp.stopReason() == StopReason.REFUSAL && resp.text().isBlank() && !resp.hasToolCalls()) {
                throw new BizException(AiError.MODEL_REFUSED);
            }
            return resp;
        } catch (ModelCallException e) {
            record(profile, request, listener != null, start, TokenUsage.ZERO, e.getMessage());
            log.warn("模型调用失败：{}（{}）用途 {}：{}", profile.name(), profile.model(), request.purpose(), e.getMessage());
            throw switch (e.getKind()) {
                case TIMEOUT -> new BizException(AiError.MODEL_TIMEOUT, AiError.MODEL_TIMEOUT.localizedMessage(), e);
                default -> e.getStatus() == 429 ? new BizException(AiError.MODEL_BUSY, Messages.get("ai.model.rateLimited", String.valueOf(e.getMessage())), e)
                        : new BizException(AiError.MODEL_CALL_FAILED, Messages.get("ai.model.callFailed", String.valueOf(e.getMessage())), e);
            };
        } finally {
            permits.release();
        }
    }

    private void acquire() {
        try {
            if (!permits.tryAcquire(props.getModel().getAcquireTimeout().toMillis(), TimeUnit.MILLISECONDS)) {
                throw new BizException(AiError.MODEL_BUSY);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException(AiError.MODEL_BUSY);
        }
    }

    private void record(ModelProfile profile, ChatRequest request, boolean streamed, long startNanos, TokenUsage usage,
                        String error) {
        AiCallLog l = new AiCallLog();
        l.setPurpose(request.purpose().name());
        l.setProfileId(profile.id());
        l.setProtocol(profile.protocol().name());
        l.setModel(profile.model());
        l.setUserId(SecurityContexts.principal().map(AuthPrincipal::userId).orElse(null));
        l.setStreamed(streamed);
        l.setSuccess(error == null);
        l.setDurationMs((System.nanoTime() - startNanos) / 1_000_000);
        l.setInputTokens(usage.input());
        l.setOutputTokens(usage.output());
        l.setError(error == null ? null : error.length() > 480 ? error.substring(0, 480) : error);
        l.setOccurredAt(clock.instant());
        logs.call(l);
    }
}

package io.github.xiaowuiot.vehicle.ai.setting;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.AiError;
import io.github.xiaowuiot.vehicle.ai.AiProperties;
import io.github.xiaowuiot.vehicle.ai.model.AnthropicAdapter;
import io.github.xiaowuiot.vehicle.ai.model.ChatProtocol;
import io.github.xiaowuiot.vehicle.ai.model.ModelProfile;
import io.github.xiaowuiot.vehicle.ai.model.ModelRole;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.common.OutboundAddressPolicy;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 模型档案管理。每次调用都要按用途取档案，所以解密后的档案缓存在内存（不可变快照，整体替换），改动提交后刷新。
 * key 只写不读：接口返回打码值，前端回传打码值或空表示不改。
 */
@Slf4j
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class ModelProfileService {

    private final AiModelRepository repository;
    private final AiSecrets secrets;
    private final AiProperties props;
    private volatile Map<ModelRole, ModelProfile> active;

    /**
     * @param baseUrl     OpenAI 兼容必填（填到 /v1）；Claude 可留空
     * @param apiKey      新 key；空或打码值表示不改
     * @param temperature 空表示用模型默认值
     */
    public record ModelForm(@NotBlank @Size(max = 64) String name, @NotNull ChatProtocol protocol,
                            @Size(max = 255) String baseUrl, @Size(max = 512) String apiKey,
                            @NotBlank @Size(max = 128) String model,
                            @DecimalMin("0") @DecimalMax("2") Double temperature,
                            @Min(5) @Max(600) Integer timeoutSeconds, @Min(64) @Max(128_000) Integer maxTokens,
                            Boolean useForChat, Boolean useForVision, Boolean enabled, @Size(max = 255) String remark) {
    }

    /**
     * @param apiKey           打码值（有 key 时为 ******）
     * @param apiKeyConfigured 是否填过 key
     */
    public record ModelView(Long id, String name, ChatProtocol protocol, String baseUrl, String apiKey,
                            boolean apiKeyConfigured, String model, Double temperature, int timeoutSeconds, int maxTokens,
                            boolean useForChat, boolean useForVision, boolean enabled, String remark,
                            Instant createdAt, Instant updatedAt) {
    }

    /** 某个用途当前生效的档案；没配置（或停用）时为空。 */
    public Optional<ModelProfile> resolve(ModelRole role) {
        Map<ModelRole, ModelProfile> snapshot = active;
        if (snapshot == null) {
            snapshot = reload();
        }
        return Optional.ofNullable(snapshot.get(role));
    }

    public ModelProfile profile(long id) {
        return toProfile(find(id));
    }

    @Transactional(readOnly = true)
    public List<ModelView> list() {
        return repository.findAllByOrderByIdAsc().stream().map(ModelProfileService::view).toList();
    }

    @Transactional
    public ModelView create(ModelForm form) {
        AiModel m = new AiModel();
        apply(m, form);
        repository.save(m);
        exclusive(m);
        refreshAfterCommit();
        return view(m);
    }

    @Transactional
    public ModelView update(long id, ModelForm form) {
        AiModel m = find(id);
        apply(m, form);
        repository.save(m);
        exclusive(m);
        refreshAfterCommit();
        return view(m);
    }

    @Transactional
    public void delete(long id) {
        repository.delete(find(id));
        refreshAfterCommit();
    }

    /** 同一用途只能有一个档案：新选中的顶掉旧的。 */
    private void exclusive(AiModel chosen) {
        for (AiModel other : repository.findAll()) {
            if (other.getId().equals(chosen.getId())) {
                continue;
            }
            boolean changed = false;
            if (chosen.isUseForChat() && other.isUseForChat()) {
                other.setUseForChat(false);
                changed = true;
            }
            if (chosen.isUseForVision() && other.isUseForVision()) {
                other.setUseForVision(false);
                changed = true;
            }
            if (changed) {
                repository.save(other);
            }
        }
    }

    private void apply(AiModel m, ModelForm f) {
        String baseUrl = f.baseUrl() == null ? null : f.baseUrl().strip();
        if (baseUrl != null && !baseUrl.isEmpty()) {
            try {
                URI uri = URI.create(baseUrl);
                if (!"http".equals(uri.getScheme()) && !"https".equals(uri.getScheme()) || uri.getHost() == null) {
                    throw new IllegalArgumentException();
                }
            } catch (IllegalArgumentException e) {
                throw BizException.badRequest(Messages.get("ai.profile.badUrl"));
            }
            new OutboundAddressPolicy(props.getOutbound()).check(baseUrl, CommonError.BAD_REQUEST);
        } else if (f.protocol() == ChatProtocol.OPENAI) {
            throw BizException.badRequest(Messages.get("ai.profile.urlRequired"));
        }
        String newBaseUrl = baseUrl == null || baseUrl.isEmpty() ? null : baseUrl;
        boolean keyKept = AiSecrets.unchanged(f.apiKey());
        // 换了接口地址还沿用旧 key，等于把看不到的 key 发给新地址：要求重新填写
        boolean targetChanged = m.getId() != null
                && (!Objects.equals(m.getBaseUrl(), newBaseUrl) || m.getProtocol() != f.protocol());
        if (keyKept && targetChanged && m.getApiKey() != null && !m.getApiKey().isEmpty()) {
            throw BizException.badRequest(Messages.get("ai.profile.keyAgain"));
        }
        m.setName(f.name().strip());
        m.setProtocol(f.protocol());
        m.setBaseUrl(newBaseUrl);
        if (!keyKept) {
            m.setApiKey(secrets.encrypt(f.apiKey().strip()));
        }
        m.setModel(f.model().strip());
        m.setTemperature(f.temperature());
        m.setTimeoutSeconds(f.timeoutSeconds() == null ? 60 : f.timeoutSeconds());
        m.setMaxTokens(f.maxTokens() == null ? 4096 : f.maxTokens());
        m.setUseForChat(Boolean.TRUE.equals(f.useForChat()));
        m.setUseForVision(Boolean.TRUE.equals(f.useForVision()));
        if (f.enabled() != null) {
            m.setEnabled(f.enabled());
        }
        m.setRemark(f.remark());
    }

    private AiModel find(long id) {
        return repository.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("ai.profile.name")));
    }

    private void refreshAfterCommit() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    active = null;
                }
            });
        } else {
            active = null;
        }
    }

    private Map<ModelRole, ModelProfile> reload() {
        Map<ModelRole, ModelProfile> map = new EnumMap<>(ModelRole.class);
        for (AiModel m : repository.findAllByOrderByIdAsc()) {
            if (!m.isEnabled()) {
                continue;
            }
            try {
                if (m.isUseForChat()) {
                    map.putIfAbsent(ModelRole.CHAT, toProfile(m));
                }
                if (m.isUseForVision()) {
                    map.putIfAbsent(ModelRole.VISION, toProfile(m));
                }
            } catch (IllegalStateException e) {
                log.error("模型档案 {} 的 key 解密失败，已跳过：{}", m.getName(), e.getMessage());
            }
        }
        Map<ModelRole, ModelProfile> snapshot = Map.copyOf(map);
        active = snapshot;
        return snapshot;
    }

    private ModelProfile toProfile(AiModel m) {
        if (m.getProtocol() == null) {
            throw BizException.i18n(AiError.MODEL_NOT_CONFIGURED, "ai.profile.noProtocol");
        }
        String baseUrl = m.getBaseUrl() == null && m.getProtocol() == ChatProtocol.ANTHROPIC
                ? AnthropicAdapter.DEFAULT_BASE_URL : m.getBaseUrl();
        return new ModelProfile(m.getId(), m.getName(), m.getProtocol(), baseUrl, secrets.decrypt(m.getApiKey()),
                m.getModel(), m.getTemperature(), Duration.ofSeconds(m.getTimeoutSeconds()), m.getMaxTokens());
    }

    private static ModelView view(AiModel m) {
        return new ModelView(m.getId(), m.getName(), m.getProtocol(), m.getBaseUrl(), AiSecrets.mask(m.getApiKey()),
                m.getApiKey() != null && !m.getApiKey().isEmpty(), m.getModel(), m.getTemperature(),
                m.getTimeoutSeconds(), m.getMaxTokens(), m.isUseForChat(), m.isUseForVision(), m.isEnabled(),
                m.getRemark(), m.getCreatedAt(), m.getUpdatedAt());
    }
}

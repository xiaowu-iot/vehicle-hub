package io.github.xiaowuiot.vehicle.ai.mcp;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.security.AuthPrincipal;
import io.github.xiaowuiot.vehicle.platform.security.AuthorityCache;
import io.github.xiaowuiot.vehicle.platform.security.SecurityContexts;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/**
 * MCP 访问密钥：创建（明文只返回一次）、校验、停用、删除。
 * <p>
 * 校验在每个 MCP 请求上做，按哈希缓存 1 分钟；密钥变更时本节点立即失效。最后使用时间最多每分钟写一次库。
 * 非超级管理员只能给自己建密钥：密钥按绑定用户的权限执行，给别人建等于借用别人的权限。
 */
@Slf4j
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
public class McpKeyService {

    static final String PREFIX = "vhk_";
    private static final Duration TOUCH_INTERVAL = Duration.ofMinutes(1);

    private final McpKeyRepository repository;
    private final AuthorityCache authorities;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final Cache<String, Optional<McpPrincipal>> cache = Caffeine.newBuilder().maximumSize(10_000)
            .expireAfterWrite(Duration.ofMinutes(1)).build();
    /** 最近写过使用时间的密钥，节流用 */
    private final Cache<Long, Instant> touched = Caffeine.newBuilder().maximumSize(10_000)
            .expireAfterWrite(TOUCH_INTERVAL).build();

    public McpKeyService(McpKeyRepository repository, AuthorityCache authorities, TransactionTemplate tx, Clock clock) {
        this.repository = repository;
        this.authorities = authorities;
        this.tx = tx;
        this.clock = clock;
    }

    /**
     * 通过校验的密钥。
     */
    public record McpPrincipal(long keyId, String keyName, long userId, boolean allowWrite, Instant expiresAt) {
    }

    /**
     * @param userId     绑定的用户，空表示当前用户
     * @param allowWrite 允许写工具（只生成待确认动作），默认否
     * @param expiresAt  过期时间，空表示不过期
     */
    public record KeyForm(@NotBlank @Size(max = 64) String name, Long userId, Boolean allowWrite, Instant expiresAt,
                          @Size(max = 255) String remark) {
    }

    public record KeyView(long id, String name, String keyPrefix, long userId, String username, boolean allowWrite,
                          boolean enabled, Instant expiresAt, Instant lastUsedAt, String createdBy, String remark,
                          Instant createdAt) {
    }

    /**
     * @param key 密钥明文，只在这里出现一次
     */
    public record CreatedKey(KeyView info, String key) {
    }

    public CreatedKey create(KeyForm form) {
        AuthPrincipal me = SecurityContexts.requirePrincipal();
        long userId = form.userId() == null ? me.userId() : form.userId();
        if (userId != me.userId() && !me.superAdmin()) {
            throw BizException.i18n(CommonError.FORBIDDEN, "ai.mcpKey.adminOnly");
        }
        AuthorityCache.UserAuthority user = authorities.get(userId).filter(AuthorityCache.UserAuthority::enabled)
                .orElseThrow(() -> BizException.badRequest(Messages.get("ai.mcpKey.userMissing")));
        if (form.expiresAt() != null && form.expiresAt().isBefore(clock.instant())) {
            throw BizException.badRequest(Messages.get("ai.mcpKey.expired"));
        }
        byte[] secret = new byte[32];
        random.nextBytes(secret);
        String plain = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        McpKey k = new McpKey();
        k.setName(form.name().strip());
        k.setKeyPrefix(plain.substring(0, 12));
        k.setKeyHash(hash(plain));
        k.setUserId(userId);
        k.setAllowWrite(Boolean.TRUE.equals(form.allowWrite()));
        k.setExpiresAt(form.expiresAt());
        k.setCreatedBy(me.username());
        k.setRemark(form.remark());
        McpKey saved = tx.execute(s -> repository.save(k));
        log.info("{} 创建了 MCP 密钥 #{}（{}），绑定用户 {}，{}", me.username(), saved.getId(), saved.getName(), user.username(),
                saved.isAllowWrite() ? "允许写工具" : "只读");
        return new CreatedKey(view(saved), plain);
    }

    public List<KeyView> list() {
        AuthPrincipal me = SecurityContexts.requirePrincipal();
        List<McpKey> keys = me.superAdmin() ? repository.findAllByOrderByIdDesc() : repository.findByUserIdOrderByIdDesc(me.userId());
        return keys.stream().map(this::view).toList();
    }

    public KeyView setEnabled(long id, boolean enabled) {
        McpKey saved = tx.execute(s -> {
            McpKey k = owned(id);
            k.setEnabled(enabled);
            return repository.save(k);
        });
        invalidate();
        return view(saved);
    }

    public void delete(long id) {
        tx.executeWithoutResult(s -> repository.delete(owned(id)));
        invalidate();
    }

    /** 校验请求带的密钥。无效、停用、过期都返回空。 */
    public Optional<McpPrincipal> authenticate(String token) {
        if (token == null || !token.startsWith(PREFIX) || token.length() > 128) {
            return Optional.empty();
        }
        String hash = hash(token);
        Optional<McpPrincipal> p = cache.get(hash, h -> repository.findByKeyHash(h).filter(McpKey::isEnabled)
                .map(k -> new McpPrincipal(k.getId(), k.getName(), k.getUserId(), k.isAllowWrite(), k.getExpiresAt())));
        Instant now = clock.instant();
        if (p.isEmpty() || p.get().expiresAt() != null && p.get().expiresAt().isBefore(now)) {
            return Optional.empty();
        }
        touch(p.get().keyId(), now);
        return p;
    }

    private void touch(long keyId, Instant now) {
        if (touched.getIfPresent(keyId) != null) {
            return;
        }
        touched.put(keyId, now);
        try {
            tx.executeWithoutResult(s -> repository.touch(keyId, now));
        } catch (RuntimeException e) {
            log.debug("更新 MCP 密钥使用时间失败：{}", e.toString());
        }
    }

    private McpKey owned(long id) {
        AuthPrincipal me = SecurityContexts.requirePrincipal();
        McpKey k = repository.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("ai.mcpKey.name")));
        if (!me.superAdmin() && k.getUserId() != me.userId()) {
            throw BizException.i18n(CommonError.FORBIDDEN, "ai.mcpKey.ownOnly");
        }
        return k;
    }

    private void invalidate() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    cache.invalidateAll();
                }
            });
        }
        cache.invalidateAll();
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private KeyView view(McpKey k) {
        String username = authorities.get(k.getUserId()).map(AuthorityCache.UserAuthority::username).orElse(null);
        return new KeyView(k.getId(), k.getName(), k.getKeyPrefix(), k.getUserId(), username, k.isAllowWrite(), k.isEnabled(),
                k.getExpiresAt(), k.getLastUsedAt(), k.getCreatedBy(), k.getRemark(), k.getCreatedAt());
    }
}

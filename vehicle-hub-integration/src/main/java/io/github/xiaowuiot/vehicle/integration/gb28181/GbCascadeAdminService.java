package io.github.xiaowuiot.vehicle.integration.gb28181;

import io.github.xiaowuiot.protocol.gb28181.cascade.CatalogEntry;
import io.github.xiaowuiot.protocol.gb28181.cascade.UpstreamStatus;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.integration.IntegrationError;
import io.github.xiaowuiot.vehicle.integration.support.ConfigChanged;
import io.github.xiaowuiot.vehicle.integration.support.OutboundGuard;
import io.github.xiaowuiot.vehicle.integration.support.ScopeGuard;
import io.github.xiaowuiot.vehicle.integration.support.SecretCipher;
import io.github.xiaowuiot.vehicle.integration.support.VehicleScope;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.HashSet;

/**
 * 上级国标平台配置的管理。注册密码只写不读（接口返回打码值）。保存后立即生效：连接参数改了的先注销再重新注册。
 */
@Service
@ConditionalOnHubRole(HubRole.INTEGRATION)
@RequiredArgsConstructor
public class GbCascadeAdminService {

    private static final String GB_CODE = "\\d{20}";
    private static final String TYPE_CODE = "\\d{3}";

    /**
     * 上级表单。
     *
     * @param serverDomain     上级 SIP 域，空表示取上级编码前 10 位
     * @param password         注册密码，修改时留空或传打码值表示不改
     * @param catalogMode      TREE 组织树 / FLAT 平铺
     * @param codePrefix       通道编码前 10 位，空表示取本平台编码前 10 位
     * @param catalogPerPacket 目录应答每包几条
     * @param subStream        推给上级用子码流
     */
    public record UpstreamForm(@NotBlank @Size(max = 64) String name,
                               @NotBlank @Pattern(regexp = GB_CODE) String serverId,
                               @Size(max = 20) String serverDomain, @NotBlank @Size(max = 128) String serverHost,
                               @Min(1) @Max(65535) int serverPort, String transport,
                               @NotBlank @Pattern(regexp = GB_CODE) String localId, @Size(max = 64) String password,
                               @Min(60) @Max(86400) Integer expires, @Min(5) @Max(600) Integer keepaliveInterval,
                               @Min(1) @Max(10) Integer keepaliveMaxMisses, @NotNull VehicleScope scope,
                               String catalogMode, @Pattern(regexp = "|\\d{10}") String codePrefix,
                               @Pattern(regexp = "|" + TYPE_CODE) String groupType,
                               @Pattern(regexp = "|" + TYPE_CODE) String orgType,
                               @Pattern(regexp = "|" + TYPE_CODE) String channelType,
                               @Min(1) @Max(50) Integer catalogPerPacket, @Size(max = 64) String rootName,
                               Boolean subStream, Boolean enabled, @Size(max = 255) String remark) {
    }

    /**
     * @param passwordSet 设置了注册密码（密码本身不返回）
     * @param rootCode    组织树根节点的编码
     */
    public record UpstreamView(Long id, String name, String serverId, String serverDomain, String serverHost,
                               int serverPort, String transport, String localId, String password, boolean passwordSet,
                               int expires, int keepaliveInterval, int keepaliveMaxMisses, VehicleScope scope,
                               String catalogMode, String codePrefix, String groupType, String orgType,
                               String channelType, int catalogPerPacket, String rootName, String rootCode,
                               boolean subStream, boolean enabled, String remark, Instant createdAt,
                               Instant updatedAt, Runtime runtime) {
    }

    /**
     * 运行状态。
     *
     * @param state     CONNECTING / REGISTERING / REGISTERED / FAILED / STOPPED；没启用为 DISABLED
     * @param plays     当前点播数
     */
    public record Runtime(String state, String reason, Instant registeredAt, Instant expiresAt,
                          Instant lastKeepaliveAt, int keepaliveMisses, int plays, int subscriptions,
                          Instant nextRetryAt) {
    }

    /** 目录预览 */
    public record CatalogPreview(int total, int channels, List<Map<String, String>> items) {
    }

    private final GbCascadeUpstreamRepository repo;
    private final ObjectProvider<GbCascadeService> service;
    private final SecretCipher cipher;
    private final ScopeGuard scopeGuard;
    private final OutboundGuard outbound;
    private final ApplicationEventPublisher events;

    @Transactional(readOnly = true)
    public List<UpstreamView> list() {
        return repo.findAll().stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public UpstreamView get(long id) {
        return view(find(id));
    }

    @Transactional
    public UpstreamView create(UpstreamForm form) {
        if (repo.existsByName(form.name().trim())) {
            throw BizException.i18n(IntegrationError.NAME_EXISTS, "gbcascade.nameExists", form.name());
        }
        GbCascadeUpstream u = new GbCascadeUpstream();
        apply(u, form);
        repo.save(u);
        changed(u.getId());
        return view(u);
    }

    @Transactional
    public UpstreamView update(long id, UpstreamForm form) {
        GbCascadeUpstream u = find(id);
        if (repo.existsByNameAndIdNot(form.name().trim(), id)) {
            throw BizException.i18n(IntegrationError.NAME_EXISTS, "gbcascade.nameExists", form.name());
        }
        apply(u, form);
        repo.saveAndFlush(u);
        changed(id);
        return view(u);
    }

    @Transactional
    public void delete(long id) {
        repo.delete(find(id));
        changed(id);
    }

    @Transactional
    public UpstreamView setEnabled(long id, boolean enabled) {
        GbCascadeUpstream u = find(id);
        u.setEnabled(enabled);
        repo.saveAndFlush(u);
        changed(id);
        return view(u);
    }

    /** 按现在保存的配置生成目录（最多返回前 {@code limit} 项），配置上级时核对用 */
    public CatalogPreview preview(long id, int limit) {
        GbCascadeService s = service.getIfAvailable();
        if (s == null) {
            throw BizException.i18n(IntegrationError.INVALID_CONFIG, "gbcascade.disabled");
        }
        GbCascadeUpstream u = find(id);
        List<CatalogEntry> all = s.preview(CascadeConfig.of(u, null));
        String channelPrefix = configPrefix(u) + u.getChannelType();
        int channels = (int) all.stream().filter(e -> e.deviceId().startsWith(channelPrefix)).count();
        List<Map<String, String>> items = all.stream().limit(Math.max(1, Math.min(limit, 500)))
                .map(e -> Map.of("deviceId", e.deviceId(), "name", e.name() == null ? "" : e.name(),
                        "parentId", e.field("ParentID") == null ? "" : e.field("ParentID"),
                        "status", e.field("Status") == null ? "" : e.field("Status")))
                .toList();
        return new CatalogPreview(all.size(), channels, items);
    }

    private void apply(GbCascadeUpstream u, UpstreamForm f) {
        scopeGuard.check(f.scope());
        outbound.validate(f.serverHost().trim());
        String channelType = or(f.channelType(), "131");
        String orgType = or(f.orgType(), "216");
        String groupType = or(f.groupType(), "215");
        if (new HashSet<>(List.of(channelType, orgType, groupType)).size() < 3) {
            throw BizException.i18n(IntegrationError.INVALID_CONFIG, "gbcascade.typeClash");
        }
        if (f.serverId().equals(f.localId())) {
            throw BizException.i18n(IntegrationError.INVALID_CONFIG, "gbcascade.sameId");
        }
        u.setName(f.name().trim());
        u.setServerId(f.serverId());
        u.setServerDomain(blank(f.serverDomain()) ? null : f.serverDomain().trim());
        u.setServerHost(f.serverHost().trim());
        u.setServerPort(f.serverPort());
        u.setTransport("TCP".equalsIgnoreCase(f.transport()) ? "TCP" : "UDP");
        u.setLocalId(f.localId());
        if (!SecretCipher.unchanged(f.password())) {
            u.setPassword(cipher.encrypt(f.password()));
        }
        u.setExpires(f.expires() == null ? 3600 : f.expires());
        u.setKeepaliveInterval(f.keepaliveInterval() == null ? 60 : f.keepaliveInterval());
        u.setKeepaliveMaxMisses(f.keepaliveMaxMisses() == null ? 3 : f.keepaliveMaxMisses());
        u.setScopeType(f.scope().type().name());
        u.setScopeIds(f.scope().idsText());
        u.setCatalogMode("FLAT".equalsIgnoreCase(f.catalogMode()) ? "FLAT" : "TREE");
        u.setCodePrefix(blank(f.codePrefix()) ? null : f.codePrefix().trim());
        u.setGroupType(groupType);
        u.setOrgType(orgType);
        u.setChannelType(channelType);
        u.setCatalogPerPacket(f.catalogPerPacket() == null ? 8 : f.catalogPerPacket());
        u.setRootName(blank(f.rootName()) ? null : f.rootName().trim());
        u.setSubStream(f.subStream() == null || f.subStream());
        if (f.enabled() != null) {
            u.setEnabled(f.enabled());
        }
        u.setRemark(f.remark());
    }

    private GbCascadeUpstream find(long id) {
        return repo.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("gbcascade.upstream")));
    }

    private UpstreamView view(GbCascadeUpstream u) {
        CascadeConfig c = CascadeConfig.of(u, null);
        return new UpstreamView(u.getId(), u.getName(), u.getServerId(), u.getServerDomain(), u.getServerHost(),
                u.getServerPort(), u.getTransport(), u.getLocalId(), SecretCipher.mask(u.getPassword()),
                !blank(u.getPassword()), u.getExpires(), u.getKeepaliveInterval(), u.getKeepaliveMaxMisses(),
                c.scope(), u.getCatalogMode(), u.getCodePrefix(), u.getGroupType(), u.getOrgType(),
                u.getChannelType(), u.getCatalogPerPacket(), u.getRootName(), c.rootCode(), u.isSubStream(),
                u.isEnabled(), u.getRemark(), u.getCreatedAt(), u.getUpdatedAt(), runtime(u));
    }

    private Runtime runtime(GbCascadeUpstream u) {
        GbCascadeService s = service.getIfAvailable();
        if (!u.isEnabled() || s == null) {
            return new Runtime("DISABLED", null, null, null, null, 0, 0, 0, null);
        }
        UpstreamStatus st = s.runtime(u.getId()).orElse(null);
        if (st == null) {
            String error = s.status().startError();
            return new Runtime("FAILED", error, null, null, null, 0, 0, 0, null);
        }
        return new Runtime(st.state().name(), st.reason(), instant(st.registeredAt()), instant(st.expiresAt()),
                instant(st.lastKeepaliveAt()), st.keepaliveMisses(), s.plays(u.getId()).size(), st.subscriptions(),
                instant(st.nextRetryAt()));
    }

    private void changed(Long id) {
        events.publishEvent(new ConfigChanged(ConfigChanged.Area.GB28181_CASCADE, id));
    }

    private static String configPrefix(GbCascadeUpstream u) {
        return blank(u.getCodePrefix()) ? u.getLocalId().substring(0, 10) : u.getCodePrefix().trim();
    }

    private static Instant instant(long millis) {
        return millis <= 0 ? null : Instant.ofEpochMilli(millis);
    }

    private static String or(String v, String def) {
        return blank(v) ? def : v.trim().toUpperCase(Locale.ROOT);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}

package io.github.xiaowuiot.vehicle.integration.jt809;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.integration.IntegrationError;
import io.github.xiaowuiot.vehicle.integration.IntegrationProperties;
import io.github.xiaowuiot.vehicle.integration.jt809.lower.Jt809LowerService;
import io.github.xiaowuiot.vehicle.integration.support.ConfigChanged;
import io.github.xiaowuiot.vehicle.integration.support.OutboundGuard;
import io.github.xiaowuiot.vehicle.integration.support.ScopeGuard;
import io.github.xiaowuiot.vehicle.integration.support.SecretCipher;
import io.github.xiaowuiot.vehicle.integration.support.VehicleScope;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.InetAddress;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;

/**
 * 809 配置的管理：作为下级的上报链路、作为上级的下级平台台账。口令、加密参数只写不读。
 */
@Service
@ConditionalOnHubRole(HubRole.INTEGRATION)
@RequiredArgsConstructor
public class Jt809AdminService {

    /**
     * 上报链路表单。
     *
     * @param password        主链路登录口令（8 位以内），修改时留空或传打码值表示不改
     * @param m1              加密参数，三个都为空表示不改；不加密时可以不填
     * @param downLinkIp      登录时告诉上级的从链路地址，空表示用 {@code vh.public-host}
     * @param platformId      0x1201 车辆注册信息里的平台唯一编码（上级分配，11 位以内）
     */
    public record LinkForm(@NotBlank @Size(max = 64) String name, @NotBlank String upperHost,
                           @Min(1) @Max(65535) int upperPort, @Min(0) @Max(4294967295L) long userId,
                           @Size(max = 8) String password, @Min(0) @Max(4294967295L) long accessCode, String standard,
                           String protocolVersion, boolean encrypt, Long m1, Long ia1, Long ic1, String downLinkIp,
                           @Min(1) @Max(65535) Integer downLinkPort, String downLinkBind,
                           @Min(10) @Max(600) Integer linkTestSeconds, @Size(max = 11) String platformId,
                           @NotNull VehicleScope scope, Boolean enabled, @Size(max = 255) String remark) {
    }

    /**
     * @param cryptoKeysConfigured 是否已配置加密参数（参数本身不返回）
     */
    public record LinkView(Long id, String name, String upperHost, int upperPort, long userId, String password,
                           long accessCode, String standard, String protocolVersion, boolean encrypt,
                           boolean cryptoKeysConfigured, String downLinkIp, int downLinkPort, String downLinkBind,
                           int linkTestSeconds, String platformId, VehicleScope scope, boolean enabled, String remark,
                           Instant createdAt, Instant updatedAt, Jt809LowerService.LinkRuntime runtime) {
    }

    /**
     * 下级平台表单。
     *
     * @param ipWhitelist  允许的来源 IP 或 IPv4 CIDR，逗号分隔，空表示不限
     * @param downLinkHost 下级登录时报的从链路地址在内网时，用这里的地址代替
     */
    public record SubordinateForm(@NotBlank @Size(max = 64) String name, @Min(0) @Max(4294967295L) long accessCode,
                                  @Min(0) @Max(4294967295L) long userId, @Size(max = 8) String password,
                                  String standard, String protocolVersion, boolean encrypt, Long m1, Long ia1, Long ic1,
                                  @Size(max = 512) String ipWhitelist, @Size(max = 128) String downLinkHost,
                                  Boolean enabled, @Size(max = 255) String remark) {
    }

    public record SubordinateView(Long id, String name, long accessCode, long userId, String password, String standard,
                                  String protocolVersion, boolean encrypt, boolean cryptoKeysConfigured,
                                  String ipWhitelist, String downLinkHost, boolean enabled, String remark,
                                  Instant createdAt, Instant updatedAt) {
    }

    private final Jt809LinkConfigRepository links;
    private final Jt809SubordinateRepository subordinates;
    private final ObjectProvider<Jt809LowerService> lower;
    private final SecretCipher cipher;
    private final ScopeGuard scopeGuard;
    private final ApplicationEventPublisher events;
    private final IntegrationProperties props;
    private final OutboundGuard outbound;

    // ======================= 上报链路 =======================

    @Transactional(readOnly = true)
    public List<LinkView> links() {
        return links.findAll().stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public LinkView link(long id) {
        return view(findLink(id));
    }

    @Transactional
    public LinkView createLink(LinkForm form) {
        if (links.existsByName(form.name().trim())) {
            throw BizException.i18n(IntegrationError.NAME_EXISTS, "jt809.link.nameExists", form.name());
        }
        if (SecretCipher.unchanged(form.password())) {
            throw BizException.i18n(IntegrationError.INVALID_CONFIG, "jt809.link.passwordRequired");
        }
        Jt809LinkConfig c = new Jt809LinkConfig();
        apply(c, form);
        links.save(c);
        changed(ConfigChanged.Area.JT809_LINK, c.getId());
        return view(c);
    }

    @Transactional
    public LinkView updateLink(long id, LinkForm form) {
        Jt809LinkConfig c = findLink(id);
        if (links.existsByNameAndIdNot(form.name().trim(), id)) {
            throw BizException.i18n(IntegrationError.NAME_EXISTS, "jt809.link.nameExists", form.name());
        }
        apply(c, form);
        links.saveAndFlush(c);
        changed(ConfigChanged.Area.JT809_LINK, id);
        return view(c);
    }

    @Transactional
    public void deleteLink(long id) {
        links.delete(findLink(id));
        changed(ConfigChanged.Area.JT809_LINK, id);
    }

    @Transactional
    public LinkView setLinkEnabled(long id, boolean enabled) {
        Jt809LinkConfig c = findLink(id);
        c.setEnabled(enabled);
        if (enabled) {
            checkPort(c);
        }
        links.saveAndFlush(c);
        changed(ConfigChanged.Area.JT809_LINK, id);
        return view(c);
    }

    private void apply(Jt809LinkConfig c, LinkForm f) {
        scopeGuard.check(f.scope());
        outbound.validate(f.upperHost());
        c.setName(f.name().trim());
        c.setUpperHost(f.upperHost().trim());
        c.setUpperPort(f.upperPort());
        c.setUserId(f.userId());
        if (!SecretCipher.unchanged(f.password())) {
            c.setPassword(cipher.encrypt(f.password()));
        }
        c.setAccessCode(f.accessCode());
        c.setStandard(Jt809Configs.standard(f.standard()));
        c.setProtocolVersion(versionText(f.protocolVersion()));
        c.setEncrypt(f.encrypt());
        c.setCryptoKeys(keys(f.m1(), f.ia1(), f.ic1(), c.getCryptoKeys(), f.encrypt()));
        c.setDownLinkIp(blank(f.downLinkIp()) ? null : f.downLinkIp().trim());
        c.setDownLinkPort(f.downLinkPort() == null ? 7812 : f.downLinkPort());
        c.setDownLinkBind(blank(f.downLinkBind()) ? null : f.downLinkBind().trim());
        c.setLinkTestSeconds(f.linkTestSeconds() == null ? 60 : f.linkTestSeconds());
        c.setPlatformId(f.platformId());
        c.setScopeType(f.scope().type().name());
        c.setScopeIds(f.scope().idsText());
        if (f.enabled() != null) {
            c.setEnabled(f.enabled());
        }
        c.setRemark(f.remark());
        if (c.isEnabled()) {
            checkPort(c);
        }
    }

    /** 每条链路一个从链路服务端，端口不能重复，也不能和上级角色的端口冲突。 */
    private void checkPort(Jt809LinkConfig c) {
        boolean clash = links.findByEnabledTrue().stream()
                .anyMatch(o -> !o.getId().equals(c.getId()) && o.getDownLinkPort() == c.getDownLinkPort());
        var upper = props.getJt809().getUpper();
        if (clash || upper.isEnabled() && upper.getPort() == c.getDownLinkPort()) {
            throw BizException.i18n(IntegrationError.INVALID_CONFIG, "jt809.link.slavePortInUse", String.valueOf(c.getDownLinkPort()));
        }
    }

    private Jt809LinkConfig findLink(long id) {
        return links.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("jt809.link")));
    }

    private LinkView view(Jt809LinkConfig c) {
        Jt809LowerService s = lower.getIfAvailable();
        return new LinkView(c.getId(), c.getName(), c.getUpperHost(), c.getUpperPort(), c.getUserId(),
                SecretCipher.mask(c.getPassword()), c.getAccessCode(), c.getStandard(), c.getProtocolVersion(),
                c.isEncrypt(), !blank(c.getCryptoKeys()), c.getDownLinkIp(), c.getDownLinkPort(), c.getDownLinkBind(),
                c.getLinkTestSeconds(), c.getPlatformId(), VehicleScope.of(c.getScopeType(), c.getScopeIds(), false),
                c.isEnabled(), c.getRemark(), c.getCreatedAt(), c.getUpdatedAt(),
                s == null ? null : s.linkRuntime(c.getId()));
    }

    // ======================= 下级平台台账 =======================

    @Transactional(readOnly = true)
    public List<SubordinateView> subordinates() {
        return subordinates.findAll().stream().map(this::view).toList();
    }

    @Transactional
    public SubordinateView createSubordinate(SubordinateForm form) {
        if (subordinates.existsByAccessCode(form.accessCode())) {
            throw BizException.i18n(IntegrationError.NAME_EXISTS, "jt809.sub.accessCodeExists", form.accessCode());
        }
        if (SecretCipher.unchanged(form.password())) {
            throw BizException.i18n(IntegrationError.INVALID_CONFIG, "jt809.sub.passwordRequired");
        }
        Jt809Subordinate s = new Jt809Subordinate();
        apply(s, form);
        subordinates.save(s);
        changed(ConfigChanged.Area.JT809_SUBORDINATE, s.getId());
        return view(s);
    }

    @Transactional
    public SubordinateView updateSubordinate(long id, SubordinateForm form) {
        Jt809Subordinate s = findSubordinate(id);
        if (subordinates.existsByAccessCodeAndIdNot(form.accessCode(), id)) {
            throw BizException.i18n(IntegrationError.NAME_EXISTS, "jt809.sub.accessCodeExists", form.accessCode());
        }
        apply(s, form);
        subordinates.saveAndFlush(s);
        changed(ConfigChanged.Area.JT809_SUBORDINATE, id);
        return view(s);
    }

    @Transactional
    public void deleteSubordinate(long id) {
        subordinates.delete(findSubordinate(id));
        changed(ConfigChanged.Area.JT809_SUBORDINATE, id);
    }

    @Transactional
    public SubordinateView setSubordinateEnabled(long id, boolean enabled) {
        Jt809Subordinate s = findSubordinate(id);
        s.setEnabled(enabled);
        subordinates.saveAndFlush(s);
        changed(ConfigChanged.Area.JT809_SUBORDINATE, id);
        return view(s);
    }

    private void apply(Jt809Subordinate s, SubordinateForm f) {
        s.setName(f.name().trim());
        s.setAccessCode(f.accessCode());
        s.setUserId(f.userId());
        if (!SecretCipher.unchanged(f.password())) {
            s.setPassword(cipher.encrypt(f.password()));
        }
        s.setStandard(Jt809Configs.standard(f.standard()));
        s.setProtocolVersion(versionText(f.protocolVersion()));
        s.setEncrypt(f.encrypt());
        s.setCryptoKeys(keys(f.m1(), f.ia1(), f.ic1(), s.getCryptoKeys(), f.encrypt()));
        s.setIpWhitelist(whitelist(f.ipWhitelist()));
        if (!blank(f.downLinkHost())) {
            outbound.validate(f.downLinkHost());
        }
        s.setDownLinkHost(blank(f.downLinkHost()) ? null : f.downLinkHost().trim());
        if (f.enabled() != null) {
            s.setEnabled(f.enabled());
        }
        s.setRemark(f.remark());
    }

    private Jt809Subordinate findSubordinate(long id) {
        return subordinates.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("jt809.subordinate")));
    }

    private SubordinateView view(Jt809Subordinate s) {
        return new SubordinateView(s.getId(), s.getName(), s.getAccessCode(), s.getUserId(), SecretCipher.mask(s.getPassword()),
                s.getStandard(), s.getProtocolVersion(), s.isEncrypt(), !blank(s.getCryptoKeys()), s.getIpWhitelist(),
                s.getDownLinkHost(), s.isEnabled(), s.getRemark(), s.getCreatedAt(), s.getUpdatedAt());
    }

    // ======================= 工具 =======================

    /** 三个加密参数要么都填（更新），要么都空（沿用）；开了加密却从没配过参数要报错。 */
    private String keys(Long m1, Long ia1, Long ic1, String stored, boolean encrypt) {
        if (m1 == null && ia1 == null && ic1 == null) {
            if (encrypt && blank(stored)) {
                throw BizException.i18n(IntegrationError.INVALID_CONFIG, "jt809.crypto.required");
            }
            return stored;
        }
        if (m1 == null || ia1 == null || ic1 == null) {
            throw BizException.i18n(IntegrationError.INVALID_CONFIG, "jt809.crypto.together");
        }
        return cipher.encrypt(new Jt809Configs.CryptoKeys(m1, ia1, ic1).text());
    }

    private static String versionText(String v) {
        String text = blank(v) ? "1.2.15" : v.trim();
        Jt809Configs.versionBytes(text);
        return text;
    }

    /** 白名单只收 IP 字面量（不做 DNS 解析：登录校验在 IO 线程里）。 */
    private static String whitelist(String text) {
        if (blank(text)) {
            return null;
        }
        List<String> items = Arrays.stream(text.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        for (String item : items) {
            String ip = item.contains("/") ? item.substring(0, item.indexOf('/')) : item;
            if (!ip.matches("[0-9.]+") && !ip.contains(":")) {
                throw BizException.i18n(IntegrationError.INVALID_CONFIG, "jt809.whitelist.ipOnly", item);
            }
            try {
                InetAddress.getByName(ip);
            } catch (Exception e) {
                throw BizException.i18n(IntegrationError.INVALID_CONFIG, "jt809.whitelist.badFormat", item);
            }
        }
        return String.join(",", items);
    }

    private void changed(ConfigChanged.Area area, Long id) {
        events.publishEvent(new ConfigChanged(area, id));
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}

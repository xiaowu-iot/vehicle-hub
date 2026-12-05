package io.github.xiaowuiot.vehicle.integration.forward;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.integration.IntegrationError;
import io.github.xiaowuiot.vehicle.integration.support.ConfigChanged;
import io.github.xiaowuiot.vehicle.integration.support.OutboundGuard;
import io.github.xiaowuiot.vehicle.integration.support.ScopeGuard;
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

import java.time.Instant;
import java.util.List;

/**
 * 808 转发目标的管理。
 */
@Service
@ConditionalOnHubRole(HubRole.INTEGRATION)
@RequiredArgsConstructor
public class ForwardTargetService {

    /**
     * @param protocolVersion FOLLOW（跟随终端，原样转发）/ V2011 / V2013 / V2019
     * @param heartbeatSeconds 链路空闲多久发一次心跳
     * @param cacheLimit       上游断线期间每台车最多缓存几个位置
     */
    public record Form(@NotBlank @Size(max = 64) String name, @NotBlank @Size(max = 128) String host,
                       @Min(1) @Max(65535) int port, @NotNull ForwardVersion protocolVersion, @NotNull VehicleScope scope,
                       @Min(10) @Max(600) Integer heartbeatSeconds, @Min(0) @Max(100_000) Integer cacheLimit,
                       Boolean enabled, @Size(max = 255) String remark) {
    }

    public record View(Long id, String name, String host, int port, ForwardVersion protocolVersion, VehicleScope scope,
                       int heartbeatSeconds, int cacheLimit, boolean enabled, String remark, Instant createdAt,
                       Instant updatedAt, ForwardService.TargetRuntime runtime) {
    }

    private final ForwardTargetRepository targets;
    private final ForwardAuthCodeRepository authCodes;
    private final ObjectProvider<ForwardService> service;
    private final ScopeGuard scopeGuard;
    private final ApplicationEventPublisher events;
    private final OutboundGuard outbound;

    @Transactional(readOnly = true)
    public List<View> list() {
        return targets.findAll().stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public View get(long id) {
        return view(find(id));
    }

    @Transactional
    public View create(Form form) {
        if (targets.existsByName(form.name().trim())) {
            throw BizException.i18n(IntegrationError.NAME_EXISTS, "forward.target.nameExists", form.name());
        }
        ForwardTarget t = new ForwardTarget();
        apply(t, form);
        targets.save(t);
        changed(t.getId());
        return view(t);
    }

    @Transactional
    public View update(long id, Form form) {
        ForwardTarget t = find(id);
        if (targets.existsByNameAndIdNot(form.name().trim(), id)) {
            throw BizException.i18n(IntegrationError.NAME_EXISTS, "forward.target.nameExists", form.name());
        }
        boolean upstreamChanged = !t.getHost().equals(form.host().trim()) || t.getPort() != form.port();
        apply(t, form);
        targets.saveAndFlush(t);
        if (upstreamChanged) {
            // 换了上游平台，旧平台分配的鉴权码作废
            authCodes.deleteByTarget(id);
        }
        changed(id);
        return view(t);
    }

    @Transactional
    public void delete(long id) {
        targets.delete(find(id));
        authCodes.deleteByTarget(id);
        changed(id);
    }

    @Transactional
    public View setEnabled(long id, boolean enabled) {
        ForwardTarget t = find(id);
        t.setEnabled(enabled);
        targets.saveAndFlush(t);
        changed(id);
        return view(t);
    }

    public List<ForwardLinkStatus> links(long id) {
        find(id);
        ForwardService s = service.getIfAvailable();
        return s == null ? List.of() : s.links(id, scopeGuard::visible);
    }

    public boolean reconnect(long id, String terminalId) {
        find(id);
        // 链路列表按数据权限过滤过，直接按终端号操作也要同样检查
        scopeGuard.checkTerminal(terminalId);
        ForwardService s = service.getIfAvailable();
        return s != null && s.reconnect(id, terminalId);
    }

    private void apply(ForwardTarget t, Form form) {
        scopeGuard.check(form.scope());
        outbound.validate(form.host());
        t.setName(form.name().trim());
        t.setHost(form.host().trim());
        t.setPort(form.port());
        t.setProtocolVersion(form.protocolVersion().name());
        t.setScopeType(form.scope().type().name());
        t.setScopeIds(form.scope().idsText());
        t.setIncludeUnregistered(form.scope().includeUnregistered());
        t.setHeartbeatSeconds(form.heartbeatSeconds() == null ? 30 : form.heartbeatSeconds());
        t.setCacheLimit(form.cacheLimit() == null ? 2000 : form.cacheLimit());
        if (form.enabled() != null) {
            t.setEnabled(form.enabled());
        }
        t.setRemark(form.remark());
    }

    private ForwardTarget find(long id) {
        return targets.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("forward.target")));
    }

    private void changed(Long id) {
        events.publishEvent(new ConfigChanged(ConfigChanged.Area.FORWARD, id));
    }

    private View view(ForwardTarget t) {
        ForwardService s = service.getIfAvailable();
        return new View(t.getId(), t.getName(), t.getHost(), t.getPort(), ForwardVersion.valueOf(t.getProtocolVersion()),
                VehicleScope.of(t.getScopeType(), t.getScopeIds(), t.isIncludeUnregistered()), t.getHeartbeatSeconds(),
                t.getCacheLimit(), t.isEnabled(), t.getRemark(), t.getCreatedAt(), t.getUpdatedAt(),
                s == null ? null : s.runtime(t.getId()));
    }
}

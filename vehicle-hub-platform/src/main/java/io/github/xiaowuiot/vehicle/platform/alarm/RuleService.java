package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.platform.common.DataScope;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.github.xiaowuiot.vehicle.platform.common.PlatformError;
import io.github.xiaowuiot.vehicle.platform.common.Schedule;
import io.github.xiaowuiot.vehicle.platform.common.Specs;
import io.github.xiaowuiot.vehicle.platform.fence.Fence;
import io.github.xiaowuiot.vehicle.platform.fence.FenceRepository;
import io.github.xiaowuiot.vehicle.platform.fence.FenceService;
import io.github.xiaowuiot.vehicle.platform.fence.FenceUsage;
import io.github.xiaowuiot.vehicle.platform.monitor.VehicleIndex;
import io.github.xiaowuiot.vehicle.platform.security.DataScopeResolver;
import io.github.xiaowuiot.vehicle.platform.security.SecurityContexts;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.util.Objects;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * 报警规则和车辆限速的管理。改动在事务提交后通知规则簿重新编译（热更新）。
 */
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class RuleService implements FenceUsage {

    private final AlarmRuleRepository rules;
    private final VehicleSpeedLimitRepository speedLimits;
    private final FenceRepository fences;
    private final FenceService fenceService;
    private final RuleBook ruleBook;
    private final VehicleIndex vehicles;
    private final DataScopeResolver scopes;
    private final AccessGuard guard;
    private final JsonMapper json;
    private final ApplicationEventPublisher events;

    /**
     * @param params     规则参数，type 取值见 /api/v1/alarm-rules/types
     * @param orgIds     生效组织（含下级）
     * @param vehicleIds 生效车辆；和组织都为空时对所属组织（含下级）的全部车辆生效
     * @param level      报警级别 1 提示 2 一般 3 严重 4 紧急，不填用报警类型的默认级别
     */
    public record RuleForm(@NotBlank @Size(max = 64) String name,
                           @NotNull RuleParams params,
                           Set<Long> orgIds,
                           Set<Long> vehicleIds,
                           @Valid Schedule schedule,
                           @Min(0) @Max(4) Integer level,
                           Boolean enabled,
                           Long ownerOrgId,
                           @Size(max = 255) String remark) {
    }

    public record RuleView(long id, String name, String ruleType, RuleParams params, Set<Long> orgIds,
                           Set<Long> vehicleIds, Schedule schedule, int level, boolean enabled, long ownerOrgId,
                           String remark, String createdBy, Instant createdAt, Instant updatedAt) {
    }

    public record RuleQuery(String keyword, String ruleType, Boolean enabled) {
    }

    /** 规则类型说明（前端据此渲染参数表单）。 */
    public record RuleTypeView(String type, String name, String params, List<String> alarmTypes) {
    }

    public record SpeedLimitView(long vehicleId, String plateNo, int speedLimit) {
    }

    public record SpeedLimitForm(@Schema(description = "限速 km/h，空或 0 表示取消车辆限速") @Min(0) @Max(300) Integer speedLimit) {
    }

    public static List<RuleTypeView> types() {
        return List.of(
                ruleType("OVERSPEED", List.of(AlarmCatalog.PLATFORM_OVERSPEED.code())),
                ruleType("FATIGUE", List.of(AlarmCatalog.PLATFORM_FATIGUE.code())),
                ruleType("OFFLINE_TIMEOUT", List.of(AlarmCatalog.PLATFORM_OFFLINE_TIMEOUT.code())),
                ruleType("PARKING_TIMEOUT", List.of(AlarmCatalog.PLATFORM_PARKING_TIMEOUT.code())),
                ruleType("FENCE_IN_OUT",
                        List.of(AlarmCatalog.PLATFORM_FENCE_ENTER.code(), AlarmCatalog.PLATFORM_FENCE_EXIT.code())),
                ruleType("FENCE_OVERSPEED", List.of(AlarmCatalog.PLATFORM_FENCE_OVERSPEED.code())),
                ruleType("FENCE_STAY", List.of(AlarmCatalog.PLATFORM_FENCE_STAY.code())),
                ruleType("ROUTE_DEVIATION", List.of(AlarmCatalog.PLATFORM_ROUTE_DEVIATION.code())));
    }

    private static RuleTypeView ruleType(String type, List<String> alarmTypes) {
        return new RuleTypeView(type, Messages.get("platform.ruleType." + type + ".name"),
                Messages.get("platform.ruleType." + type + ".params"), alarmTypes);
    }


    @Transactional(readOnly = true)
    public PageResult<RuleView> page(RuleQuery q, PageQuery page) {
        var spec = scopes.current().<AlarmRule>spec("ownerOrgId")
                .and(Specs.keyword(q.keyword(), "name"))
                .and(Specs.eq("ruleType", q.ruleType()))
                .and(Specs.eq("enabled", q.enabled()));
        return PageQuery.result(rules.findAll(spec, page.pageable(Sort.by(Sort.Direction.DESC, "id"))), this::view);
    }

    @Transactional(readOnly = true)
    public RuleView get(long id) {
        return view(load(id));
    }

    @Transactional
    public long create(RuleForm form) {
        AlarmRule r = new AlarmRule();
        r.setCreatedBy(SecurityContexts.operatorName());
        apply(r, form);
        long id = rules.save(r).getId();
        events.publishEvent(new RulesChanged("add rule " + id));
        return id;
    }

    @Transactional
    public void update(long id, RuleForm form) {
        apply(load(id), form);
        events.publishEvent(new RulesChanged("update rule " + id));
    }

    @Transactional
    public void setEnabled(long id, boolean enabled) {
        load(id).setEnabled(enabled);
        events.publishEvent(new RulesChanged("toggle rule " + id));
    }

    @Transactional
    public void delete(long id) {
        rules.delete(load(id));
        events.publishEvent(new RulesChanged("delete rule " + id));
    }

    // ---------------- 车辆限速 ----------------

    @Transactional(readOnly = true)
    public List<SpeedLimitView> speedLimits() {
        DataScope scope = scopes.current();
        return speedLimits.findAll().stream()
                .map(l -> {
                    var v = vehicles.get(l.getVehicleId());
                    return v == null || !scope.allows(v.orgId()) ? null
                            : new SpeedLimitView(v.id(), v.plateNo(), l.getSpeedLimit());
                })
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing(SpeedLimitView::plateNo, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    @Transactional
    public void setSpeedLimit(long vehicleId, Integer speedLimit) {
        guard.checkVehicle(vehicleId);
        var existing = speedLimits.findByVehicleId(vehicleId);
        if (speedLimit == null || speedLimit <= 0) {
            existing.ifPresent(speedLimits::delete);
        } else {
            VehicleSpeedLimit l = existing.orElseGet(VehicleSpeedLimit::new);
            l.setVehicleId(vehicleId);
            l.setSpeedLimit(speedLimit);
            speedLimits.save(l);
        }
        events.publishEvent(new RulesChanged("vehicle speed limit " + vehicleId));
    }

    // ---------------- FenceUsage ----------------

    @Override
    public List<String> referencedBy(long fenceId) {
        return rules.findAll().stream()
                .filter(r -> safeParse(r) instanceof RuleParams p && p.referencedFences().contains(fenceId))
                .map(AlarmRule::getName).toList();
    }

    public boolean referencesOrg(long orgId) {
        return rules.existsByOwnerOrgId(orgId) || rules.findAll().stream().anyMatch(r -> r.getOrgIds().contains(orgId));
    }

    // ---------------- 内部 ----------------

    private void apply(AlarmRule r, RuleForm form) {
        RuleParams params = form.params();
        params.validate();
        for (Long fenceId : params.referencedFences()) {
            Fence f = fences.findById(fenceId)
                    .orElseThrow(() -> BizException.i18n(PlatformError.RULE_INVALID, "platform.rule.fenceNotFound", String.valueOf(fenceId)));
            scopes.checkOrg(f.getOwnerOrgId());
        }
        long owner = form.ownerOrgId() != null ? form.ownerOrgId()
                : r.getOwnerOrgId() != null ? r.getOwnerOrgId() : SecurityContexts.requirePrincipal().orgId();
        scopes.checkOrg(owner);
        Set<Long> orgIds = form.orgIds() == null ? Set.of() : Set.copyOf(form.orgIds());
        Set<Long> vehicleIds = form.vehicleIds() == null ? Set.of() : Set.copyOf(form.vehicleIds());
        orgIds.forEach(scopes::checkOrg);
        vehicleIds.forEach(guard::checkVehicle);
        r.setName(form.name().trim());
        r.setRuleType(params.typeName());
        r.setParams(json.writeValueAsString(params));
        r.setOrgIds(orgIds);
        r.setVehicleIds(vehicleIds);
        r.setSchedule(form.schedule() == null || form.schedule().always() ? null
                : json.writeValueAsString(form.schedule()));
        r.setLevel(form.level() == null ? 0 : form.level());
        r.setEnabled(form.enabled() == null || form.enabled());
        r.setOwnerOrgId(owner);
        r.setRemark(form.remark());
    }

    private AlarmRule load(long id) {
        AlarmRule r = rules.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("platform.entity.alarmRule")));
        scopes.checkOrg(r.getOwnerOrgId());
        return r;
    }

    private RuleParams safeParse(AlarmRule r) {
        try {
            return ruleBook.parse(r.getParams());
        } catch (RuntimeException e) {
            return null;
        }
    }

    private RuleView view(AlarmRule r) {
        return new RuleView(r.getId(), r.getName(), r.getRuleType(), safeParse(r), r.getOrgIds(), r.getVehicleIds(),
                fenceService.schedule(r.getSchedule()), r.getLevel(), r.isEnabled(), r.getOwnerOrgId(), r.getRemark(),
                r.getCreatedBy(), r.getCreatedAt(), r.getUpdatedAt());
    }
}

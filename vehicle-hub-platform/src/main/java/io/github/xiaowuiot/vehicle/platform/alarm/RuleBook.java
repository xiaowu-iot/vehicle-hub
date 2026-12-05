package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.platform.PlatformProperties;
import io.github.xiaowuiot.vehicle.platform.common.Schedule;
import io.github.xiaowuiot.vehicle.platform.common.TargetScope;
import io.github.xiaowuiot.vehicle.platform.fence.CompiledFence;
import io.github.xiaowuiot.vehicle.platform.fence.Fence;
import io.github.xiaowuiot.vehicle.platform.fence.FenceIndex;
import io.github.xiaowuiot.vehicle.platform.fence.FenceRepository;
import io.github.xiaowuiot.vehicle.platform.fence.FenceService;
import io.github.xiaowuiot.vehicle.platform.fence.FenceShape;
import io.github.xiaowuiot.vehicle.platform.fence.FencesChanged;
import io.github.xiaowuiot.vehicle.platform.org.OrgHierarchy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 规则簿：把库里启用的规则和围栏编译成不可变快照（参数反序列化、组织展开下级、围栏建空间索引），
 * 再按车辆缓存「这辆车生效哪些规则、用哪些围栏」。
 * <p>
 * 热更新：规则、围栏、车辆限速变化的事务提交后整体重编译，换掉快照、清空按车缓存；引擎下一个点就按新规则判断，
 * 不用重启也不用停引擎。集群下其他节点由引擎定时调用 {@link #rebuild()} 兜底。读路径无锁。
 */
@Slf4j
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
public class RuleBook {

    private record Snapshot(long version, List<CompiledRule> rules, Map<Long, CompiledFence> fences,
                            FenceIndex index) {
    }

    /** 按车辆缓存的键：组织也带上，车辆换了组织自然命中新条目。 */
    private record Key(Long vehicleId, Long orgId) {
    }

    private final AlarmRuleRepository ruleRepository;
    private final FenceRepository fenceRepository;
    private final FenceService fenceService;
    private final OrgHierarchy hierarchy;
    private final SpeedLimits speedLimits;
    private final JsonMapper json;
    private final PlatformProperties props;
    private final ReentrantLock rebuildLock = new ReentrantLock();
    private final Map<Key, VehicleRules> perVehicle = new ConcurrentHashMap<>();
    private volatile Snapshot snapshot = new Snapshot(0, List.of(), Map.of(), FenceIndex.empty());

    public RuleBook(AlarmRuleRepository ruleRepository, FenceRepository fenceRepository, FenceService fenceService,
                    OrgHierarchy hierarchy, SpeedLimits speedLimits, JsonMapper json, PlatformProperties props) {
        this.ruleRepository = ruleRepository;
        this.fenceRepository = fenceRepository;
        this.fenceService = fenceService;
        this.hierarchy = hierarchy;
        this.speedLimits = speedLimits;
        this.json = json;
        this.props = props;
    }

    public VehicleRules rulesFor(DeviceRef device) {
        Snapshot s = snapshot;
        if (s.rules().isEmpty()) {
            return VehicleRules.NONE;
        }
        Key key = new Key(device.vehicleId(), device.orgId());
        VehicleRules cached = perVehicle.get(key);
        if (cached != null && cached.version() == s.version()) {
            return cached;
        }
        VehicleRules resolved = resolve(s, key);
        // 快照在解析期间被换掉了就不缓存，下次按新快照算
        if (snapshot == s) {
            perVehicle.put(key, resolved);
        }
        return resolved;
    }

    public long version() {
        return snapshot.version();
    }

    public int ruleCount() {
        return snapshot.rules().size();
    }

    public int fenceCount() {
        return snapshot.fences().size();
    }

    /** 全量重编译。单个规则 / 围栏数据坏了只跳过它，不影响其他规则。 */
    public void rebuild() {
        rebuildLock.lock();
        try {
            Map<Long, CompiledFence> fences = new LinkedHashMap<>();
            for (Fence f : fenceRepository.findByEnabledTrue()) {
                try {
                    fences.put(f.getId(), fenceService.compile(f, expand(f.getOrgIds(), f.getVehicleIds())));
                } catch (RuntimeException e) {
                    log.warn("围栏 {}（{}）编译失败，已跳过：{}", f.getId(), f.getName(), e.getMessage());
                }
            }
            List<CompiledRule> rules = new ArrayList<>();
            for (AlarmRule r : ruleRepository.findByEnabledTrue()) {
                try {
                    rules.add(compile(r));
                } catch (RuntimeException e) {
                    log.warn("报警规则 {}（{}）编译失败，已跳过：{}", r.getId(), r.getName(), e.getMessage());
                }
            }
            var cfg = props.getFence();
            FenceIndex index = new FenceIndex(fences.values(), cfg.getGridSize(), cfg.getMaxCellsPerFence());
            snapshot = new Snapshot(snapshot.version() + 1, List.copyOf(rules), Map.copyOf(fences), index);
            perVehicle.clear();
            speedLimits.reload();
            log.debug("报警规则已编译：{} 条规则，{} 个围栏（大围栏 {} 个）", rules.size(), fences.size(), index.largeCount());
        } finally {
            rebuildLock.unlock();
        }
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void onRulesChanged(RulesChanged e) {
        rebuildQuietly();
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void onFencesChanged(FencesChanged e) {
        rebuildQuietly();
    }

    public void rebuildQuietly() {
        try {
            rebuild();
        } catch (RuntimeException e) {
            log.warn("报警规则重新编译失败，沿用旧规则：{}", e.toString());
        }
    }

    CompiledRule compile(AlarmRule r) {
        RuleParams params = parse(r.getParams());
        params.validate();
        Schedule schedule = schedule(r.getSchedule());
        boolean noTarget = r.getOrgIds().isEmpty() && r.getVehicleIds().isEmpty();
        TargetScope scope = noTarget ? expand(Set.of(r.getOwnerOrgId()), Set.of())
                : expand(r.getOrgIds(), r.getVehicleIds());
        return new CompiledRule(r.getId(), r.getName(), r.getLevel(), params, schedule, scope);
    }

    RuleParams parse(String text) {
        try {
            return json.readValue(text, RuleParams.class);
        } catch (JacksonException e) {
            throw new IllegalStateException("规则参数无法解析：" + e.getOriginalMessage());
        }
    }

    Schedule schedule(String text) {
        return fenceService.schedule(text);
    }

    private TargetScope expand(Set<Long> orgIds, Set<Long> vehicleIds) {
        Set<Long> orgs = new HashSet<>();
        for (Long org : orgIds) {
            orgs.addAll(hierarchy.subtree(org));
        }
        return new TargetScope(vehicleIds, orgs);
    }

    private static VehicleRules resolve(Snapshot s, Key key) {
        List<VehicleRules.Binding> bindings = new ArrayList<>();
        Map<Long, CompiledFence> used = new HashMap<>();
        for (CompiledRule r : s.rules()) {
            if (!r.scope().covers(key.vehicleId(), key.orgId())) {
                continue;
            }
            Set<Long> fenceIds = Set.of();
            if (r.params().usesFences()) {
                Set<Long> wanted = r.params().referencedFences();
                Set<Long> ids = new HashSet<>();
                for (CompiledFence f : s.fences().values()) {
                    boolean picked = wanted.isEmpty() || wanted.contains(f.id());
                    boolean shapeOk = !(r.params() instanceof RuleParams.RouteDeviation) || f.shape() == FenceShape.ROUTE;
                    if (picked && shapeOk && f.appliesTo(key.vehicleId(), key.orgId())) {
                        ids.add(f.id());
                        used.put(f.id(), f);
                    }
                }
                if (ids.isEmpty()) {
                    continue;
                }
                fenceIds = Set.copyOf(ids);
            }
            bindings.add(new VehicleRules.Binding(r, fenceIds));
        }
        return new VehicleRules(s.version(), List.copyOf(bindings), Map.copyOf(used), s.index());
    }
}

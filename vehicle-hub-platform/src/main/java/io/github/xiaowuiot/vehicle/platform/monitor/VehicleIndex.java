package io.github.xiaowuiot.vehicle.platform.monitor;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.device.DirectoryChanged;
import io.github.xiaowuiot.vehicle.platform.vehicle.Vehicle;
import io.github.xiaowuiot.vehicle.platform.vehicle.VehicleRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 车辆简表的内存索引：监控列表、概览每次都要按组织 / 状态 / 关键字筛全量车辆，在内存里做比每次查库快得多
 * （10 万辆车约 20MB）。台账变更时只重载受影响的车辆；集群下其他节点每 10 分钟全量对齐一次。
 */
@Slf4j
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
public class VehicleIndex {

    private static final int PAGE = 2000;

    private final VehicleRepository vehicles;
    private final Map<Long, VehicleBrief> briefs = new ConcurrentHashMap<>();
    private final ReentrantLock loadLock = new ReentrantLock();
    private volatile boolean loaded;

    public VehicleIndex(VehicleRepository vehicles) {
        this.vehicles = vehicles;
    }

    public record VehicleBrief(long id, String plateNo, int plateColor, String vin, String vehicleType, String icon,
                               long orgId) {

        static VehicleBrief of(Vehicle v) {
            return new VehicleBrief(v.getId(), v.getPlateNo(), v.getPlateColor(), v.getVin(), v.getVehicleType(),
                    v.getIcon(), v.getOrgId());
        }
    }

    public Collection<VehicleBrief> all() {
        ensureLoaded();
        return briefs.values();
    }

    public VehicleBrief get(long id) {
        ensureLoaded();
        return briefs.get(id);
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void onChanged(DirectoryChanged e) {
        if (!loaded || e.vehicleIds().isEmpty()) {
            return;
        }
        Set<Long> missing = new HashSet<>(e.vehicleIds());
        for (Vehicle v : vehicles.findAllById(e.vehicleIds())) {
            briefs.put(v.getId(), VehicleBrief.of(v));
            missing.remove(v.getId());
        }
        missing.forEach(briefs::remove);
    }

    @Scheduled(fixedDelay = 600_000, initialDelay = 600_000)
    public void reload() {
        Map<Long, VehicleBrief> fresh = loadAll();
        briefs.keySet().retainAll(fresh.keySet());
        briefs.putAll(fresh);
        loaded = true;
    }

    private void ensureLoaded() {
        if (loaded) {
            return;
        }
        loadLock.lock();
        try {
            if (!loaded) {
                briefs.putAll(loadAll());
                loaded = true;
            }
        } finally {
            loadLock.unlock();
        }
    }

    private Map<Long, VehicleBrief> loadAll() {
        Map<Long, VehicleBrief> out = new ConcurrentHashMap<>();
        for (int page = 0; ; page++) {
            List<Vehicle> batch = vehicles.findAll(PageRequest.of(page, PAGE, Sort.by("id"))).getContent();
            batch.forEach(v -> out.put(v.getId(), VehicleBrief.of(v)));
            if (batch.size() < PAGE) {
                break;
            }
        }
        log.debug("车辆索引加载 {} 辆", out.size());
        return out;
    }
}

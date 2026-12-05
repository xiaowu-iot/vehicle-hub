package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 车辆限速的内存副本：超速判断在上行链路上，不能每个点查一次库。改动时整体重载（条数不多）。
 */
@Slf4j
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class SpeedLimits {

    private final VehicleSpeedLimitRepository repository;
    private volatile Map<Long, Integer> limits = Map.of();

    public Integer of(long vehicleId) {
        return limits.get(vehicleId);
    }

    public void reload() {
        try {
            Map<Long, Integer> next = new HashMap<>();
            repository.findAll().forEach(l -> next.put(l.getVehicleId(), l.getSpeedLimit()));
            limits = Map.copyOf(next);
        } catch (RuntimeException e) {
            log.warn("加载车辆限速失败，沿用上次的：{}", e.toString());
        }
    }
}

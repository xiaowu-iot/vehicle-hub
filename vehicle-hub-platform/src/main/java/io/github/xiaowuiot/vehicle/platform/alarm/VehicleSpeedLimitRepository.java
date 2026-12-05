package io.github.xiaowuiot.vehicle.platform.alarm;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface VehicleSpeedLimitRepository extends JpaRepository<VehicleSpeedLimit, Long> {

    Optional<VehicleSpeedLimit> findByVehicleId(Long vehicleId);
}

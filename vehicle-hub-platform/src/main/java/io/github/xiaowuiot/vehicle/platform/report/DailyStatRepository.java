package io.github.xiaowuiot.vehicle.platform.report;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.Optional;

public interface DailyStatRepository extends JpaRepository<DailyStat, Long>, JpaSpecificationExecutor<DailyStat> {

    Optional<DailyStat> findByVehicleIdAndStatDate(Long vehicleId, String statDate);
}

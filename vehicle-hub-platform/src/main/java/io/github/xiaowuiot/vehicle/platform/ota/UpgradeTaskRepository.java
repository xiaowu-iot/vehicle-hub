package io.github.xiaowuiot.vehicle.platform.ota;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.List;

public interface UpgradeTaskRepository extends JpaRepository<UpgradeTask, Long>, JpaSpecificationExecutor<UpgradeTask> {

    List<UpgradeTask> findByStatus(UpgradeTask.Status status);

    boolean existsByPackageIdAndStatus(Long packageId, UpgradeTask.Status status);
}

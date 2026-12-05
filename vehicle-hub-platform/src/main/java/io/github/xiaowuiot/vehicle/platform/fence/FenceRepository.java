package io.github.xiaowuiot.vehicle.platform.fence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface FenceRepository extends JpaRepository<Fence, Long>, JpaSpecificationExecutor<Fence> {

    List<Fence> findByEnabledTrue();

    boolean existsByOwnerOrgId(Long orgId);

    @Query("select coalesce(max(f.terminalAreaId), 0) from Fence f")
    long maxTerminalAreaId();
}

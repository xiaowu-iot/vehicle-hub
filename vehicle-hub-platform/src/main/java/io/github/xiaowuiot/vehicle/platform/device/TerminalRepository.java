package io.github.xiaowuiot.vehicle.platform.device;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface TerminalRepository extends JpaRepository<Terminal, Long>, JpaSpecificationExecutor<Terminal> {

    Optional<Terminal> findByTerminalId(String terminalId);

    boolean existsByTerminalId(String terminalId);

    List<Terminal> findByVehicleId(Long vehicleId);

    List<Terminal> findByVehicleIdIn(Collection<Long> vehicleIds);

    List<Terminal> findByTerminalIdIn(Collection<String> terminalIds);

    /** 主终端优先，其次最早绑定的。 */
    @Query("select t from Terminal t where t.vehicleId = :vehicleId order by t.primaryTerminal desc, t.id asc")
    List<Terminal> findBoundOrdered(@Param("vehicleId") long vehicleId, Pageable pageable);

    boolean existsByOrgId(Long orgId);

    boolean existsByModelId(Long modelId);

    boolean existsBySimCardId(Long simCardId);

    /** 启动预热缓存用的键集分页。 */
    @Query("select t from Terminal t where t.id > :cursor order by t.id")
    List<Terminal> page(@Param("cursor") long cursor, Pageable pageable);

    long countByStatus(DeviceStatus status);
}

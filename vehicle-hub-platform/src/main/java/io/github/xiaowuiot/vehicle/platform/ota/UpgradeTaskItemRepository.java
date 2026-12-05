package io.github.xiaowuiot.vehicle.platform.ota;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface UpgradeTaskItemRepository extends JpaRepository<UpgradeTaskItem, Long> {

    List<UpgradeTaskItem> findByTaskIdAndStatus(Long taskId, UpgradeTaskItem.Status status);

    Page<UpgradeTaskItem> findByTaskId(Long taskId, Pageable pageable);

    Page<UpgradeTaskItem> findByTerminalId(String terminalId, Pageable pageable);

    /** 终端最近一次已下发（下发中或已确认收到升级包）的明细，用来对上 0x0108 升级结果。 */
    Optional<UpgradeTaskItem> findFirstByTerminalIdAndStatusInOrderByIdDesc(String terminalId,
                                                                           Collection<UpgradeTaskItem.Status> statuses);

    Page<UpgradeTaskItem> findByTaskIdAndStatus(Long taskId, UpgradeTaskItem.Status status, Pageable pageable);

    @Query("select i.status, count(i) from UpgradeTaskItem i where i.taskId = :taskId group by i.status")
    List<Object[]> countByStatus(@Param("taskId") Long taskId);

    @Modifying
    @Query("update UpgradeTaskItem i set i.status = :to where i.taskId = :taskId and i.status in :from")
    int moveStatus(@Param("taskId") Long taskId, @Param("from") Collection<UpgradeTaskItem.Status> from,
                   @Param("to") UpgradeTaskItem.Status to);
}

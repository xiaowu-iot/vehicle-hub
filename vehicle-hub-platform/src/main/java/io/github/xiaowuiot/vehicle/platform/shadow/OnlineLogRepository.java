package io.github.xiaowuiot.vehicle.platform.shadow;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;

public interface OnlineLogRepository extends JpaRepository<OnlineLog, Long>, JpaSpecificationExecutor<OnlineLog> {

    @Modifying
    @Query("delete from OnlineLog o where o.occurredAt < :before")
    int deleteBefore(@Param("before") Instant before);
}

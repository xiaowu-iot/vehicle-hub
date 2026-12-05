package io.github.xiaowuiot.vehicle.platform.archive;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;

public interface EnergyRecordRepository extends JpaRepository<EnergyRecord, Long>, JpaSpecificationExecutor<EnergyRecord> {

    @Modifying
    @Query("delete from EnergyRecord r where r.occurredAt < :before")
    int deleteBefore(@Param("before") Instant before);
}

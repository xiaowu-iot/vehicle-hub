package io.github.xiaowuiot.vehicle.platform.alarm;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;

public interface AlarmRecordRepository extends JpaRepository<AlarmRecord, Long>, JpaSpecificationExecutor<AlarmRecord> {

    @Modifying
    @Query("delete from AlarmRecord a where a.startedAt < :before and a.endedAt is not null")
    int deleteBefore(@Param("before") Instant before);
}

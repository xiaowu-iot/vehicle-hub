package io.github.xiaowuiot.vehicle.platform.alarm;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface AlarmHandleLogRepository extends JpaRepository<AlarmHandleLog, Long> {

    List<AlarmHandleLog> findByAlarmIdOrderByHandledAtAsc(Long alarmId);

    @Modifying
    @Query("delete from AlarmHandleLog h where h.handledAt < :before")
    int deleteBefore(@Param("before") Instant before);
}

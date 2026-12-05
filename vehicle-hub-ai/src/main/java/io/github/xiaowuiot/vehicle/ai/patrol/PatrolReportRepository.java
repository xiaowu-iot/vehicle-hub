package io.github.xiaowuiot.vehicle.ai.patrol;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;

public interface PatrolReportRepository extends JpaRepository<PatrolReport, Long> {

    Page<PatrolReport> findBySeverityInOrderByStartedAtDesc(Collection<String> severities, Pageable pageable);

    Page<PatrolReport> findAllByOrderByStartedAtDesc(Pageable pageable);

    @Modifying
    @Query("delete from PatrolReport r where r.startedAt < :before")
    int deleteBefore(@Param("before") Instant before);
}

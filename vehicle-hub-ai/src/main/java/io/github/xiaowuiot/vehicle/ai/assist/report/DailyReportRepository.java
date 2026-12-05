package io.github.xiaowuiot.vehicle.ai.assist.report;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface DailyReportRepository extends JpaRepository<DailyReport, Long> {

    Optional<DailyReport> findByReportDay(String reportDay);

    Page<DailyReport> findAllByOrderByReportDayDesc(Pageable pageable);
}

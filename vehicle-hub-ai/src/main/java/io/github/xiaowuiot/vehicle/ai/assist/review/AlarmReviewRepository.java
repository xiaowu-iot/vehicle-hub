package io.github.xiaowuiot.vehicle.ai.assist.review;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AlarmReviewRepository extends JpaRepository<AlarmReview, Long>, JpaSpecificationExecutor<AlarmReview> {

    Optional<AlarmReview> findByAlarmKey(String alarmKey);

    List<AlarmReview> findByAlarmKeyIn(Collection<String> alarmKeys);
}

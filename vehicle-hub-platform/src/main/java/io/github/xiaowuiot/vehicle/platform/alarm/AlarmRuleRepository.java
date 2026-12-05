package io.github.xiaowuiot.vehicle.platform.alarm;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.List;

public interface AlarmRuleRepository extends JpaRepository<AlarmRule, Long>, JpaSpecificationExecutor<AlarmRule> {

    List<AlarmRule> findByEnabledTrue();

    boolean existsByOwnerOrgId(Long orgId);
}

package io.github.xiaowuiot.vehicle.integration.jt809;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface Jt809SubordinateRepository extends JpaRepository<Jt809Subordinate, Long> {

    boolean existsByAccessCode(long accessCode);

    boolean existsByAccessCodeAndIdNot(long accessCode, Long id);

    List<Jt809Subordinate> findByEnabledTrue();
}

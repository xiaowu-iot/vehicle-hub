package io.github.xiaowuiot.vehicle.integration.jt809;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface Jt809LinkConfigRepository extends JpaRepository<Jt809LinkConfig, Long> {

    boolean existsByName(String name);

    boolean existsByNameAndIdNot(String name, Long id);

    List<Jt809LinkConfig> findByEnabledTrue();
}

package io.github.xiaowuiot.vehicle.integration.gb28181;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface GbCascadeUpstreamRepository extends JpaRepository<GbCascadeUpstream, Long> {

    boolean existsByName(String name);

    boolean existsByNameAndIdNot(String name, Long id);

    List<GbCascadeUpstream> findByEnabledTrue();
}

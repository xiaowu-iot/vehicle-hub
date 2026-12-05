package io.github.xiaowuiot.vehicle.platform.device;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.Optional;

public interface TerminalModelRepository extends JpaRepository<TerminalModel, Long>, JpaSpecificationExecutor<TerminalModel> {

    Optional<TerminalModel> findByMakerAndModel(String maker, String model);

    boolean existsBySensorTemplateId(Long sensorTemplateId);
}

package io.github.xiaowuiot.vehicle.platform.device;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.Optional;

public interface PendingRegistrationRepository extends JpaRepository<PendingRegistration, Long>,
        JpaSpecificationExecutor<PendingRegistration> {

    Optional<PendingRegistration> findByTerminalId(String terminalId);
}

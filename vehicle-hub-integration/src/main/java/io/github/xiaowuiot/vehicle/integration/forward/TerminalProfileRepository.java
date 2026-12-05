package io.github.xiaowuiot.vehicle.integration.forward;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface TerminalProfileRepository extends JpaRepository<TerminalProfile, Long> {

    Optional<TerminalProfile> findByTerminalId(String terminalId);
}

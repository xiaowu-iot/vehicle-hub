package io.github.xiaowuiot.vehicle.integration.forward;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

public interface ForwardAuthCodeRepository extends JpaRepository<ForwardAuthCode, Long> {

    Optional<ForwardAuthCode> findByTargetIdAndTerminalId(Long targetId, String terminalId);

    @Transactional
    @Modifying
    @Query("delete from ForwardAuthCode a where a.targetId = :targetId and a.terminalId = :terminalId")
    int deleteCode(Long targetId, String terminalId);

    @Transactional
    @Modifying
    @Query("delete from ForwardAuthCode a where a.targetId = :targetId")
    int deleteByTarget(Long targetId);
}

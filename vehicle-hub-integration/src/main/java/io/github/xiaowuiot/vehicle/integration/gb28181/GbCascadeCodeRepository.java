package io.github.xiaowuiot.vehicle.integration.gb28181;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface GbCascadeCodeRepository extends JpaRepository<GbCascadeCode, Long> {

    @Query("select coalesce(max(c.serial), 0) from GbCascadeCode c where c.seq = :seq")
    int maxSerial(@Param("seq") String seq);
}

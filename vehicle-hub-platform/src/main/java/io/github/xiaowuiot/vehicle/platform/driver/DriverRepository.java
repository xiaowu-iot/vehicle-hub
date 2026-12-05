package io.github.xiaowuiot.vehicle.platform.driver;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.Optional;

public interface DriverRepository extends JpaRepository<Driver, Long>, JpaSpecificationExecutor<Driver> {

    Optional<Driver> findByCertificateNo(String certificateNo);

    boolean existsByOrgId(Long orgId);
}

package io.github.xiaowuiot.vehicle.platform.vehicle;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface VehicleRepository extends JpaRepository<Vehicle, Long>, JpaSpecificationExecutor<Vehicle> {

    Optional<Vehicle> findByPlateNoAndPlateColor(String plateNo, int plateColor);

    Optional<Vehicle> findFirstByPlateNoOrderByIdAsc(String plateNo);

    Optional<Vehicle> findByVin(String vin);

    boolean existsByOrgId(Long orgId);

    @Query("select v.orgId from Vehicle v where v.id = :id")
    Optional<Long> findOrgId(@Param("id") long id);
}

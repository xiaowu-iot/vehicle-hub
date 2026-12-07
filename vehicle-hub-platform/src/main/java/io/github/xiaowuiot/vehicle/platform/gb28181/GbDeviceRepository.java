package io.github.xiaowuiot.vehicle.platform.gb28181;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface GbDeviceRepository extends JpaRepository<GbDevice, Long>, JpaSpecificationExecutor<GbDevice> {

    Optional<GbDevice> findByDeviceId(String deviceId);

    boolean existsByDeviceId(String deviceId);

    List<GbDevice> findByDeviceIdIn(Collection<String> deviceIds);

    boolean existsByOrgId(Long orgId);
}

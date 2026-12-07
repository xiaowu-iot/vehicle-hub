package io.github.xiaowuiot.vehicle.platform.gb28181;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface GbChannelRepository extends JpaRepository<GbChannel, Long> {

    List<GbChannel> findByDeviceIdOrderByChannelId(String deviceId);

    Optional<GbChannel> findByDeviceIdAndChannelId(String deviceId, String channelId);

    List<GbChannel> findByChannelId(String channelId);

    List<GbChannel> findByVehicleIdOrderByDeviceIdAscChannelIdAsc(Long vehicleId);

    List<GbChannel> findByVehicleIdIn(Collection<Long> vehicleIds);

    /** 设备绑了车的通道里最早的那个：位置、数据权限按它的车辆算 */
    Optional<GbChannel> findFirstByDeviceIdAndVehicleIdIsNotNullOrderByIdAsc(String deviceId);

    long countByDeviceId(String deviceId);

    void deleteByDeviceId(String deviceId);
}

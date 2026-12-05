package io.github.xiaowuiot.vehicle.access.session;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;

import java.time.Duration;

/**
 * 终端号 → {@link DeviceRef}。
 * <p>
 * 808 直接用 {@link DeviceDirectory#resolve}（契约要求实现方带缓存，档案变更由实现方失效）。
 * VIN 查询契约里没有缓存要求，32960 每 10 秒一帧，这里加一层短期缓存兜底，档案变更最多延迟一分钟生效。
 */
public class DeviceResolver {

    private final DeviceDirectory directory;
    private final Cache<String, DeviceRef> byVin = Caffeine.newBuilder()
            .maximumSize(100_000)
            .expireAfterWrite(Duration.ofMinutes(1))
            .build();

    public DeviceResolver(DeviceDirectory directory) {
        this.directory = directory;
    }

    public DeviceRef jt808(String terminalId) {
        return directory.resolve(terminalId);
    }

    public DeviceRef vin(String vin) {
        return byVin.get(vin, v -> directory.findByVin(v).orElseGet(() -> DeviceRef.unregistered(v)));
    }

    public DeviceRef resolve(AccessProtocol protocol, String terminalId) {
        return switch (protocol) {
            case JT808 -> jt808(terminalId);
            case GB32960, HJ1239 -> vin(terminalId);
        };
    }
}

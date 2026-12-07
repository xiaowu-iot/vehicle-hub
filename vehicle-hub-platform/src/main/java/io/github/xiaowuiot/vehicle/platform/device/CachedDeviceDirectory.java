package io.github.xiaowuiot.vehicle.platform.device;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.platform.PlatformProperties;
import io.github.xiaowuiot.vehicle.platform.gb28181.GbChannel;
import io.github.xiaowuiot.vehicle.platform.gb28181.GbChannelRepository;
import io.github.xiaowuiot.vehicle.platform.gb28181.GbDevice;
import io.github.xiaowuiot.vehicle.platform.gb28181.GbDeviceRepository;
import io.github.xiaowuiot.vehicle.platform.vehicle.Vehicle;
import io.github.xiaowuiot.vehicle.platform.vehicle.VehicleRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * 终端目录（core {@link DeviceDirectory} 的实现）：每条上行消息都要查，全部走 Caffeine 缓存。
 * <ul>
 *   <li>主缓存：终端号 → {@link DeviceEntry}，未建档的终端也缓存（负缓存），避免陌生终端反复打到数据库</li>
 *   <li>二级索引：车辆 / VIN / 车牌 → 终端号，再回主缓存取</li>
 *   <li>启动后在后台把全部终端预热进缓存，上行链路上基本不会碰到未命中</li>
 *   <li>台账变更由 {@link DirectoryChanged} 在事务提交后按键精确失效；集群下其他节点靠过期时间兜底</li>
 * </ul>
 */
@Slf4j
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
public class CachedDeviceDirectory implements DeviceDirectory {

    private static final int PRELOAD_PAGE = 1000;

    private final TerminalRepository terminals;
    private final VehicleRepository vehicles;
    private final GbDeviceRepository gbDevices;
    private final GbChannelRepository gbChannels;
    private final LoadingCache<String, DeviceEntry> entries;
    private final LoadingCache<Long, Optional<String>> byVehicle;
    private final LoadingCache<String, Optional<String>> byVin;
    private final LoadingCache<String, Optional<String>> byPlate;

    public CachedDeviceDirectory(TerminalRepository terminals, VehicleRepository vehicles, GbDeviceRepository gbDevices,
                                 GbChannelRepository gbChannels, PlatformProperties props) {
        this.terminals = terminals;
        this.vehicles = vehicles;
        this.gbDevices = gbDevices;
        this.gbChannels = gbChannels;
        var cfg = props.getDirectory();
        this.entries = Caffeine.newBuilder().maximumSize(cfg.getMaximumSize())
                .expireAfterWrite(cfg.getExpireAfterWrite()).recordStats().build(this::load);
        this.byVehicle = Caffeine.newBuilder().maximumSize(cfg.getMaximumSize())
                .expireAfterWrite(cfg.getExpireAfterWrite()).build(this::loadByVehicle);
        this.byVin = Caffeine.newBuilder().maximumSize(cfg.getMaximumSize())
                .expireAfterWrite(cfg.getExpireAfterWrite()).build(this::loadByVin);
        this.byPlate = Caffeine.newBuilder().maximumSize(cfg.getMaximumSize())
                .expireAfterWrite(cfg.getExpireAfterWrite()).build(this::loadByPlate);
    }

    // ---------------- DeviceDirectory ----------------

    @Override
    public DeviceRef resolve(String terminalId) {
        return entry(terminalId).ref();
    }

    @Override
    public Optional<DeviceRef> findByVin(String vin) {
        return vin == null ? Optional.empty() : byVin.get(vin).map(this::resolve);
    }

    @Override
    public Optional<DeviceRef> findByVehicle(long vehicleId) {
        return byVehicle.get(vehicleId).map(this::resolve);
    }

    @Override
    public Optional<DeviceRef> findByPlate(String plateNo, Integer plateColor) {
        String plate = Vehicle.normalizePlate(plateNo);
        return plate == null ? Optional.empty() : byPlate.get(DirectoryChanged.plateKey(plate, plateColor)).map(this::resolve);
    }

    // ---------------- 平台内部 ----------------

    public DeviceEntry entry(String terminalId) {
        return entries.get(terminalId);
    }

    /** 注册、鉴权时先改缓存（终端马上就会发下一条消息），库在后台写。 */
    public void put(DeviceEntry entry) {
        entries.put(entry.ref().terminalId(), entry);
    }

    public void update(String terminalId, UnaryOperator<DeviceEntry> change) {
        entries.asMap().computeIfPresent(terminalId, (k, v) -> change.apply(v));
    }

    public void invalidateTerminal(String terminalId) {
        entries.invalidate(terminalId);
    }

    public double hitRate() {
        return entries.stats().hitRate();
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void onChanged(DirectoryChanged e) {
        entries.invalidateAll(e.terminalIds());
        byVehicle.invalidateAll(e.vehicleIds());
        byVin.invalidateAll(e.vins());
        // VIN 也可能直接就是终端号（32960）
        entries.invalidateAll(e.vins());
        byPlate.invalidateAll(e.plates());
    }

    /** 启动后在虚拟线程里预热，不拖慢启动。 */
    @EventListener(ApplicationReadyEvent.class)
    public void preload() {
        Thread.ofVirtual().name("vh-directory-preload").start(() -> {
            long start = System.nanoTime();
            int count = 0;
            long cursor = Long.MIN_VALUE;
            try {
                while (true) {
                    List<Terminal> page = terminals.page(cursor, PageRequest.of(0, PRELOAD_PAGE));
                    if (page.isEmpty()) {
                        break;
                    }
                    Map<Long, Vehicle> vs = vehicles.findAllById(page.stream().map(Terminal::getVehicleId)
                                    .filter(Objects::nonNull).distinct().toList())
                            .stream().collect(Collectors.toMap(Vehicle::getId, Function.identity()));
                    for (Terminal t : page) {
                        entries.asMap().putIfAbsent(t.getTerminalId(), toEntry(t, vs.get(t.getVehicleId())));
                    }
                    count += page.size();
                    cursor = page.getLast().getId();
                }
                log.info("终端目录预热完成：{} 台，耗时 {} ms", count, (System.nanoTime() - start) / 1_000_000);
            } catch (RuntimeException e) {
                log.warn("终端目录预热失败，改为按需加载：{}", e.toString());
            }
        });
    }

    private DeviceEntry load(String terminalId) {
        return terminals.findByTerminalId(terminalId)
                .map(t -> toEntry(t, t.getVehicleId() == null ? null : vehicles.findById(t.getVehicleId()).orElse(null)))
                .or(() -> loadGb(terminalId))
                .orElseGet(() -> DeviceEntry.unregistered(terminalId));
    }

    static DeviceEntry toEntry(Terminal t, Vehicle v) {
        DeviceRef ref = new DeviceRef(t.getTerminalId(), t.getId(),
                v == null ? null : v.getId(),
                v == null ? null : v.getPlateNo(),
                v == null ? null : v.getPlateColor(),
                v == null ? null : v.getVin(),
                v != null ? v.getOrgId() : t.getOrgId());
        return new DeviceEntry(ref, t.getStatus(), t.getAuthCode(), t.getProtocolVersion(), t.getModelId(),
                t.getImei(), t.getFirmwareVersion());
    }

    private Optional<String> loadByVehicle(Long vehicleId) {
        return terminals.findBoundOrdered(vehicleId, PageRequest.of(0, 1)).stream().findFirst()
                .map(Terminal::getTerminalId);
    }

    private Optional<String> loadByVin(String vin) {
        if (terminals.existsByTerminalId(vin)) {
            return Optional.of(vin);
        }
        return vehicles.findByVin(vin).flatMap(v -> loadByVehicle(v.getId()));
    }

    private Optional<String> loadByPlate(String key) {
        int sep = key.lastIndexOf('|');
        String plate = key.substring(0, sep);
        String color = key.substring(sep + 1);
        Optional<Vehicle> v = "*".equals(color)
                ? vehicles.findFirstByPlateNoOrderByIdAsc(plate)
                : vehicles.findByPlateNoAndPlateColor(plate, Integer.parseInt(color));
        return v.flatMap(x -> loadByVehicle(x.getId()));
    }

    /**
     * 国标设备：终端号是 20 位设备编码。档案 ID 为空（不是终端台账里的终端，不参与 808 的鉴权和平台报警规则），
     * 车辆取设备里最早绑了车的通道（车载云台一般只有一个通道），组织按车辆，没绑车按设备的组织。
     */
    private Optional<DeviceEntry> loadGb(String terminalId) {
        if (terminalId.length() != 20) {
            return Optional.empty();
        }
        return gbDevices.findByDeviceId(terminalId).map(d -> {
            Vehicle v = gbChannels.findFirstByDeviceIdAndVehicleIdIsNotNullOrderByIdAsc(terminalId)
                    .map(GbChannel::getVehicleId).flatMap(vehicles::findById).orElse(null);
            return toGbEntry(d, v);
        });
    }

    static DeviceEntry toGbEntry(GbDevice d, Vehicle v) {
        DeviceRef ref = new DeviceRef(d.getDeviceId(), null,
                v == null ? null : v.getId(),
                v == null ? null : v.getPlateNo(),
                v == null ? null : v.getPlateColor(),
                v == null ? null : v.getVin(),
                v != null ? v.getOrgId() : d.getOrgId());
        return new DeviceEntry(ref, d.getStatus(), null, d.getGbVersion(), null, null, d.getFirmware());
    }
}

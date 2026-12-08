package io.github.xiaowuiot.vehicle.platform.device;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.Protocol;
import io.github.xiaowuiot.vehicle.core.video.VideoCatalog;
import io.github.xiaowuiot.vehicle.platform.org.OrganizationRepository;
import io.github.xiaowuiot.vehicle.platform.vehicle.Vehicle;
import io.github.xiaowuiot.vehicle.platform.vehicle.VehicleRepository;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 车辆视频目录（core {@link VideoCatalog} 的实现），国标级联生成目录用。
 * <p>
 * 每辆车取主终端（没有标主终端的取最早绑定的），只要启用中的 808 终端；视频通道数见 {@link #channels}，
 * 和视频监控页一致（都没配按 4 路），终端上配成 0 的车不报。
 * 整份目录缓存 30 秒：上级查目录不频繁，台账改了半分钟内生效就够。
 */
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
public class PlatformVideoCatalog implements VideoCatalog {

    private static final Duration TTL = Duration.ofSeconds(30);
    /** 终端和型号都没配通道数时按几路算（和前端 useVideoChannels 的默认值一致） */
    static final int DEFAULT_CHANNELS = 4;

    private record Snapshot(List<Org> orgs, List<VideoVehicle> vehicles, Instant at) {
    }

    private final OrganizationRepository orgs;
    private final VehicleRepository vehicles;
    private final TerminalRepository terminals;
    private final TerminalModelRepository models;
    private final Clock clock;
    private volatile Snapshot snapshot;

    public PlatformVideoCatalog(OrganizationRepository orgs, VehicleRepository vehicles, TerminalRepository terminals,
                                TerminalModelRepository models, Clock clock) {
        this.orgs = orgs;
        this.vehicles = vehicles;
        this.terminals = terminals;
        this.models = models;
        this.clock = clock;
    }

    @Override
    public List<Org> orgs() {
        return current().orgs();
    }

    @Override
    public List<VideoVehicle> vehicles() {
        return current().vehicles();
    }

    private Snapshot current() {
        Snapshot s = snapshot;
        Instant now = clock.instant();
        if (s == null || now.isAfter(s.at().plus(TTL))) {
            synchronized (this) {
                s = snapshot;
                if (s == null || now.isAfter(s.at().plus(TTL))) {
                    s = load(now);
                    snapshot = s;
                }
            }
        }
        return s;
    }

    Snapshot load(Instant now) {
        List<Org> orgList = orgs.findAll().stream()
                .map(o -> new Org(o.getId(), o.getName(), o.getParentId()))
                .sorted(Comparator.comparing(Org::id))
                .toList();
        Map<Long, Integer> modelChannels = models.findAll().stream()
                .collect(Collectors.toMap(TerminalModel::getId, TerminalModel::getVideoChannels, (a, b) -> a));
        Map<Long, Terminal> primary = new HashMap<>();
        for (Terminal t : terminals.findAll()) {
            if (t.getVehicleId() == null || t.getStatus() != DeviceStatus.ACTIVE || t.getProtocol() != Protocol.JT808) {
                continue;
            }
            primary.merge(t.getVehicleId(), t, PlatformVideoCatalog::preferred);
        }
        Map<Long, Vehicle> byId = vehicles.findAllById(primary.keySet()).stream()
                .collect(Collectors.toMap(Vehicle::getId, Function.identity()));
        List<VideoVehicle> out = new ArrayList<>();
        for (Map.Entry<Long, Terminal> e : primary.entrySet()) {
            Vehicle v = byId.get(e.getKey());
            Terminal t = e.getValue();
            if (v == null) {
                continue;
            }
            int channels = channels(t, modelChannels);
            if (channels <= 0) {
                continue;
            }
            out.add(new VideoVehicle(v.getId(), v.getPlateNo(), v.getOrgId(), t.getTerminalId(), channels));
        }
        out.sort(Comparator.comparing(VideoVehicle::vehicleId));
        return new Snapshot(orgList, List.copyOf(out), now);
    }

    /**
     * 视频通道数，和平台页面的规则一致：终端自己配的优先（配成 0 表示没有视频）；其次终端型号配的（型号上的 0 当作没配）；
     * 都没配按 {@value #DEFAULT_CHANNELS} 路。
     */
    static int channels(Terminal t, Map<Long, Integer> modelChannels) {
        if (t.getVideoChannels() != null) {
            return t.getVideoChannels();
        }
        Integer m = t.getModelId() == null ? null : modelChannels.get(t.getModelId());
        return m != null && m > 0 ? m : DEFAULT_CHANNELS;
    }

    /** 主终端优先，其次最早绑定的（ID 小的） */
    private static Terminal preferred(Terminal a, Terminal b) {
        if (a.isPrimaryTerminal() != b.isPrimaryTerminal()) {
            return a.isPrimaryTerminal() ? a : b;
        }
        return a.getId() <= b.getId() ? a : b;
    }

    /** 台账改了马上让下次查询重新加载（测试和手工刷新用） */
    public void invalidate() {
        snapshot = null;
    }
}

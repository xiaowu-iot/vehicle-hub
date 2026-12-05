package io.github.xiaowuiot.vehicle.platform.monitor;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.device.DeviceSession;
import io.github.xiaowuiot.vehicle.core.device.RawMessageLog;
import io.github.xiaowuiot.vehicle.core.device.SessionRegistry;
import io.github.xiaowuiot.vehicle.core.geo.CoordinateSystem;
import io.github.xiaowuiot.vehicle.core.geo.GeoPoint;
import io.github.xiaowuiot.vehicle.core.model.DriverIdentity;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.core.model.SafetyAlarm;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.platform.common.DataScope;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.github.xiaowuiot.vehicle.platform.device.CachedDeviceDirectory;
import io.github.xiaowuiot.vehicle.platform.org.OrgHierarchy;
import io.github.xiaowuiot.vehicle.platform.security.DataScopeResolver;
import io.github.xiaowuiot.vehicle.platform.shadow.DeviceShadow;
import io.github.xiaowuiot.vehicle.platform.shadow.ShadowService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * 实时监控：车辆台账（内存索引）+ 设备影子，全部在内存里筛选、排序、分页，不查库。
 */
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class MonitorService {

    private final VehicleIndex vehicles;
    private final ShadowService shadows;
    private final CachedDeviceDirectory directory;
    private final OrgHierarchy hierarchy;
    private final DataScopeResolver scopes;
    private final AccessGuard guard;
    private final ObjectProvider<SessionRegistry> sessions;
    private final ObjectProvider<RawMessageLog> rawLogs;
    private final Clock clock;

    /** 车辆当前状态。 */
    public enum Status {
        /** 在线且速度 ≥ 1 km/h */
        DRIVING,
        /** 在线、静止 */
        PARKED,
        OFFLINE,
        /** 从没上过线 */
        NEVER
    }

    /**
     * @param status  按状态过滤；{@code alarm=true} 只看报警中的
     * @param online  true 在线 / false 离线（含从未上线）
     */
    public record MonitorQuery(Long orgId, String keyword, Boolean online, Status status, Boolean alarm,
                               CoordinateSystem coord) {
    }

    public record VehicleStatusView(long vehicleId, String plateNo, int plateColor, String vehicleType, String icon,
                                    long orgId, String terminalId, Status status, boolean online, boolean alarming,
                                    Double lng, Double lat, Double speed, Integer direction, Integer altitude,
                                    Instant gpsTime, Instant locatedAt, Boolean accOn, Long alarmFlags,
                                    Long statusFlags, Double mileage, SafetyAlarm lastSafetyAlarm, String driverName,
                                    Instant onlineChangedAt, Instant activeAt) {
    }

    public record TerminalStateView(String terminalId, boolean online, String protocol, String remoteAddress,
                                    Instant activeAt, Map<String, Object> energy, Map<String, Object> sensors,
                                    Map<String, Object> extras) {
    }

    public record VehicleDetailView(VehicleStatusView status, String vin, DriverIdentity driver,
                                    List<TerminalStateView> terminals) {
    }

    public record Summary(int total, int online, int offline, int driving, int parked, int alarming, int neverOnline) {
    }

    public record SessionView(String terminalId, String plateNo, Long vehicleId, String protocol,
                              String protocolVersion, String nodeId, String remoteAddress, Instant connectedAt,
                              Instant lastActiveAt) {
    }

    public PageResult<VehicleStatusView> list(MonitorQuery q, PageQuery page) {
        Instant now = clock.instant();
        CoordinateSystem cs = q.coord() == null ? CoordinateSystem.WGS84 : q.coord();
        List<VehicleStatusView> matched = visible(q.orgId(), q.keyword())
                .map(v -> view(v, shadows.primaryOf(v.id()).orElse(null), now, cs))
                .filter(statusFilter(q))
                .sorted(Comparator.comparing((VehicleStatusView v) -> !v.online())
                        .thenComparing(VehicleStatusView::plateNo, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        return page.slice(matched);
    }

    public VehicleDetailView detail(long vehicleId, CoordinateSystem coord) {
        guard.checkVehicle(vehicleId);
        VehicleIndex.VehicleBrief v = Optional.ofNullable(vehicles.get(vehicleId))
                .orElseThrow(() -> BizException.notFound(Messages.get("platform.entity.vehicle")));
        List<DeviceShadow> all = shadows.ofVehicle(vehicleId);
        DeviceShadow primary = shadows.primaryOf(vehicleId).orElse(null);
        CoordinateSystem cs = coord == null ? CoordinateSystem.WGS84 : coord;
        return new VehicleDetailView(view(v, primary, clock.instant(), cs), v.vin(),
                primary == null ? null : primary.driver(),
                all.stream().map(s -> new TerminalStateView(s.terminalId(), s.online(),
                        s.protocol() == null ? null : s.protocol().name(), s.remoteAddress(), s.activeAt(), s.energy(),
                        s.sensors(), s.position() == null ? Map.of() : s.position().extras())).toList());
    }

    public Summary summary(Long orgId) {
        Instant now = clock.instant();
        int total = 0, online = 0, driving = 0, alarming = 0, never = 0;
        for (var v : (Iterable<VehicleIndex.VehicleBrief>) visible(orgId, null)::iterator) {
            total++;
            DeviceShadow s = shadows.primaryOf(v.id()).orElse(null);
            if (s == null) {
                never++;
                continue;
            }
            if (s.online()) {
                online++;
                if (s.driving()) {
                    driving++;
                }
                if (s.alarming(now)) {
                    alarming++;
                }
            }
        }
        return new Summary(total, online, total - online, driving, online - driving, alarming, never);
    }

    public PageResult<SessionView> sessions(String keyword, PageQuery page) {
        SessionRegistry registry = sessions.getIfAvailable();
        if (registry == null) {
            return PageResult.empty(page.page(), page.size());
        }
        DataScope scope = scopes.current();
        String kw = keyword == null ? null : keyword.trim().toUpperCase(Locale.ROOT);
        List<SessionView> all = registry.all().stream()
                .map(s -> session(s, directory.resolve(s.terminalId())))
                .filter(s -> scope.allows(directory.resolve(s.terminalId()).orgId()))
                .filter(s -> kw == null || s.terminalId().contains(kw)
                        || s.plateNo() != null && s.plateNo().toUpperCase(Locale.ROOT).contains(kw))
                .sorted(Comparator.comparing(SessionView::connectedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
        return page.slice(all);
    }

    public List<RawMessageLog.RawMessage> raw(String terminalId, int limit) {
        guard.checkTerminal(terminalId);
        return rawLogs.getIfAvailable(() -> RawMessageLog.NONE).recent(terminalId, Math.clamp(limit, 1, 500));
    }

    // ---------------- 内部 ----------------

    private Stream<VehicleIndex.VehicleBrief> visible(Long orgId, String keyword) {
        DataScope scope = scopes.current();
        Set<Long> orgs = orgId == null ? null : hierarchy.subtree(orgId);
        String kw = keyword == null || keyword.isBlank() ? null : keyword.trim().toUpperCase(Locale.ROOT);
        return vehicles.all().stream()
                .filter(v -> scope.allows(v.orgId()))
                .filter(v -> orgs == null || orgs.contains(v.orgId()))
                .filter(v -> kw == null || contains(v.plateNo(), kw) || contains(v.vin(), kw));
    }

    private static boolean contains(String value, String kw) {
        return value != null && value.toUpperCase(Locale.ROOT).contains(kw);
    }

    private static Predicate<VehicleStatusView> statusFilter(MonitorQuery q) {
        Predicate<VehicleStatusView> p = v -> true;
        if (q.online() != null) {
            p = p.and(v -> v.online() == q.online());
        }
        if (q.status() != null) {
            p = p.and(v -> v.status() == q.status());
        }
        if (Boolean.TRUE.equals(q.alarm())) {
            p = p.and(VehicleStatusView::alarming);
        }
        return p;
    }

    static VehicleStatusView view(VehicleIndex.VehicleBrief v, DeviceShadow s, Instant now, CoordinateSystem cs) {
        if (s == null) {
            return new VehicleStatusView(v.id(), v.plateNo(), v.plateColor(), v.vehicleType(), v.icon(), v.orgId(),
                    null, Status.NEVER, false, false, null, null, null, null, null, null, null, null, null, null, null, null,
                    null, null, null);
        }
        Position p = s.position();
        GeoPoint g = p == null || (p.lng() == 0 && p.lat() == 0) ? null
                : CoordinateSystem.WGS84.convert(p.point(), cs);
        Status status = !s.online() ? Status.OFFLINE : s.driving() ? Status.DRIVING : Status.PARKED;
        DriverIdentity d = s.driver();
        return new VehicleStatusView(v.id(), v.plateNo(), v.plateColor(), v.vehicleType(), v.icon(), v.orgId(),
                s.terminalId(), status, s.online(), s.alarming(now),
                g == null ? null : g.lng(), g == null ? null : g.lat(),
                p == null ? null : p.speed(), p == null ? null : p.direction(), p == null ? null : p.altitude(),
                p == null ? null : p.gpsTime(), s.locatedAt(), p == null ? null : p.accOn(),
                p == null ? null : p.alarmFlags(), p == null ? null : p.statusFlags(), p == null ? null : p.mileage(),
                s.safetyAlarm(), d == null || d.state() != 1 ? null : d.name(), s.onlineChangedAt(), s.activeAt());
    }

    private static SessionView session(DeviceSession s, DeviceRef ref) {
        return new SessionView(s.terminalId(), ref.plateNo(), ref.vehicleId(),
                s.protocol() == null ? null : s.protocol().name(), s.protocolVersion(), s.nodeId(), s.remoteAddress(),
                s.connectedAt(), s.lastActiveAt());
    }
}

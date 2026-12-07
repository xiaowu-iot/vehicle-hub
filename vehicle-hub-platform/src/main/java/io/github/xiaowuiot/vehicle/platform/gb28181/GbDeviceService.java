package io.github.xiaowuiot.vehicle.platform.gb28181;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.DeviceSession;
import io.github.xiaowuiot.vehicle.core.device.SessionRegistry;
import io.github.xiaowuiot.vehicle.core.gb28181.GbCredentials;
import io.github.xiaowuiot.vehicle.core.gb28181.GbPtz;
import io.github.xiaowuiot.vehicle.core.gb28181.GbSignaling;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.platform.common.DataScope;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.github.xiaowuiot.vehicle.platform.common.PlatformError;
import io.github.xiaowuiot.vehicle.platform.common.Specs;
import io.github.xiaowuiot.vehicle.platform.device.DeviceStatus;
import io.github.xiaowuiot.vehicle.platform.device.DirectoryChanged;
import io.github.xiaowuiot.vehicle.platform.security.DataScopeResolver;
import io.github.xiaowuiot.vehicle.platform.vehicle.Vehicle;
import io.github.xiaowuiot.vehicle.platform.vehicle.VehicleRepository;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 国标设备、通道的台账：登记、修改、停用，通道绑定车辆，云台控制，刷新目录；同时是 core {@link GbCredentials}
 * 的实现（接入层注册鉴权时来查密码）。设备的在线状态直接看 {@link SessionRegistry}，不落库。
 * <p>
 * 停用、删除、改密码后让设备下线，它会按新档案重新注册。设备和通道的变化发 {@link DirectoryChanged}，
 * 终端目录据此失效（国标设备编码在目录里能解析到绑定的车辆和组织）。
 */
@Slf4j
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
public class GbDeviceService implements GbCredentials {

    private static final Duration PTZ_TIMEOUT = Duration.ofSeconds(10);

    private final GbDeviceRepository devices;
    private final GbChannelRepository channels;
    private final VehicleRepository vehicles;
    private final DataScopeResolver scopes;
    private final AccessGuard guard;
    private final ApplicationEventPublisher events;
    private final ObjectProvider<SessionRegistry> sessions;
    private final ObjectProvider<GbSignaling> signaling;
    /** 设备编码 → 凭据。注册一小时一次、刷新注册更频繁，短期缓存足够；台账修改时精确失效 */
    private final Cache<String, Lookup> credentials = Caffeine.newBuilder().maximumSize(100_000)
            .expireAfterWrite(Duration.ofMinutes(1)).build();

    public GbDeviceService(GbDeviceRepository devices, GbChannelRepository channels, VehicleRepository vehicles,
                           DataScopeResolver scopes, AccessGuard guard, ApplicationEventPublisher events,
                           ObjectProvider<SessionRegistry> sessions, ObjectProvider<GbSignaling> signaling) {
        this.devices = devices;
        this.channels = channels;
        this.vehicles = vehicles;
        this.scopes = scopes;
        this.guard = guard;
        this.events = events;
        this.sessions = sessions;
        this.signaling = signaling;
    }

    /**
     * @param password 为空：新建时用默认密码；修改时保持原密码（{@code clearPassword} 为 true 时清空，改用默认密码）
     */
    public record DeviceForm(@NotBlank @Pattern(regexp = "\\d{20}", message = "{platform.gb28181.idInvalid}") String deviceId,
                             @Size(max = 128) String name,
                             @Size(max = 64) @Pattern(regexp = "\\S*", message = "{platform.gb28181.passwordInvalid}") String password,
                             Boolean clearPassword,
                             DeviceStatus status,
                             @NotNull Long orgId,
                             @Size(max = 255) String remark) {
    }

    /**
     * @param online   在线（看会话登记表）
     * @param passwordSet 有单独密码（密码本身不返回）
     */
    public record DeviceView(long id, String deviceId, String name, DeviceStatus status, long orgId, boolean online,
                             String transport, String gbVersion, String remoteAddress, String userAgent,
                             String manufacturer, String model, String firmware, int channelCount, boolean passwordSet,
                             Instant registeredAt, Instant lastOnlineAt, Instant lastOfflineAt, String remark,
                             Instant createdAt) {
    }

    /**
     * @param online 设备在线且目录里的状态是 ON
     * @param ptz    能控云台（球机、遥控枪机，或者设备没报结构类型）
     */
    public record ChannelView(long id, String deviceId, String channelId, String name, String manufacturer,
                              String model, String address, boolean online, Integer ptzType, boolean ptz,
                              Double longitude, Double latitude, String typeCode, Long vehicleId, String plateNo,
                              Map<String, String> fields) {
    }

    public record DeviceQuery(String keyword, Long orgId, DeviceStatus status, Boolean online) {
    }

    public record BindRequest(@NotNull Long vehicleId) {
    }

    public record PtzRequest(@NotNull GbPtz.Action action, @Min(1) @Max(255) Integer speed) {
    }

    // ======================= 设备 =======================

    @Transactional(readOnly = true)
    public PageResult<DeviceView> page(DeviceQuery q, PageQuery page) {
        Specification<GbDevice> spec = spec(q, scopes.current());
        if (q != null && q.online() != null) {
            // 在线状态不在库里：先按条件取出，再在内存里过滤分页（国标设备一般不多）
            List<DeviceView> all = devices.findAll(spec, Sort.by(Sort.Direction.DESC, "id")).stream()
                    .map(this::view).filter(v -> v.online() == q.online()).toList();
            return page.slice(all);
        }
        return PageQuery.result(devices.findAll(spec, page.pageable(Sort.by(Sort.Direction.DESC, "id"))), this::view);
    }

    @Transactional(readOnly = true)
    public DeviceView get(long id) {
        return view(load(id));
    }

    @Transactional
    public long create(DeviceForm form) {
        scopes.checkOrg(form.orgId());
        if (devices.existsByDeviceId(form.deviceId())) {
            throw new BizException(PlatformError.GB_DEVICE_EXISTS);
        }
        GbDevice d = new GbDevice();
        d.setDeviceId(form.deviceId());
        d.setPassword(blankToNull(form.password()));
        apply(d, form);
        GbDevice saved = devices.save(d);
        changed(saved.getDeviceId(), List.of());
        return saved.getId();
    }

    @Transactional
    public void update(long id, DeviceForm form) {
        GbDevice d = load(id);
        scopes.checkOrg(form.orgId());
        if (!d.getDeviceId().equals(form.deviceId())) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "platform.gb28181.idImmutable");
        }
        boolean passwordChanged = false;
        if (Boolean.TRUE.equals(form.clearPassword())) {
            passwordChanged = d.getPassword() != null;
            d.setPassword(null);
        } else if (form.password() != null && !form.password().isBlank()) {
            passwordChanged = !form.password().equals(d.getPassword());
            d.setPassword(form.password());
        }
        DeviceStatus before = d.getStatus();
        apply(d, form);
        changed(d.getDeviceId(), boundVehicles(d.getDeviceId()));
        if (d.getStatus() != DeviceStatus.ACTIVE && before == DeviceStatus.ACTIVE) {
            kick(d.getDeviceId(), Messages.get("platform.gb28181.kick.disabled"));
        } else if (passwordChanged) {
            kick(d.getDeviceId(), Messages.get("platform.gb28181.kick.password"));
        }
    }

    @Transactional
    public void delete(long id) {
        GbDevice d = load(id);
        List<Long> bound = boundVehicles(d.getDeviceId());
        channels.deleteByDeviceId(d.getDeviceId());
        devices.delete(d);
        changed(d.getDeviceId(), bound);
        kick(d.getDeviceId(), Messages.get("platform.gb28181.kick.deleted"));
    }

    /** 让设备重新上报目录（结果异步进库）。 */
    public void refreshCatalog(long id) {
        GbDevice d = loadReadable(id);
        await(gb().refreshCatalog(d.getDeviceId()));
        gb().refreshDeviceInfo(d.getDeviceId());
    }

    // ======================= 通道 =======================

    @Transactional(readOnly = true)
    public List<ChannelView> channels(long deviceRowId) {
        GbDevice d = loadReadable(deviceRowId);
        return views(channels.findByDeviceIdOrderByChannelId(d.getDeviceId()));
    }

    /** 车辆绑定的国标通道（视频页用）。 */
    @Transactional(readOnly = true)
    public List<ChannelView> channelsOfVehicle(long vehicleId) {
        guard.checkVehicle(vehicleId);
        return views(channels.findByVehicleIdOrderByDeviceIdAscChannelIdAsc(vehicleId));
    }

    /** 一批车辆绑定的国标通道数（视频页的车辆列表上标记用）。 */
    @Transactional(readOnly = true)
    public Map<Long, Long> channelCounts(Collection<Long> vehicleIds) {
        if (vehicleIds.isEmpty()) {
            return Map.of();
        }
        return channels.findByVehicleIdIn(vehicleIds).stream()
                .collect(Collectors.groupingBy(GbChannel::getVehicleId, Collectors.counting()));
    }

    @Transactional
    public void bind(long channelRowId, BindRequest req) {
        GbChannel c = channels.findById(channelRowId).orElseThrow(() -> BizException.notFound(
                Messages.get("platform.entity.gbChannel")));
        checkDevice(c.getDeviceId());
        guard.checkVehicle(req.vehicleId());
        Long old = c.getVehicleId();
        c.setVehicleId(req.vehicleId());
        changed(c.getDeviceId(), old == null ? List.of(req.vehicleId()) : List.of(old, req.vehicleId()));
    }

    @Transactional
    public void unbind(long channelRowId) {
        GbChannel c = channels.findById(channelRowId).orElseThrow(() -> BizException.notFound(
                Messages.get("platform.entity.gbChannel")));
        checkDevice(c.getDeviceId());
        Long old = c.getVehicleId();
        c.setVehicleId(null);
        changed(c.getDeviceId(), old == null ? List.of() : List.of(old));
    }

    /** 云台控制：按住方向键时发动作，松开发 STOP。等设备回 200 OK。 */
    public void ptz(long channelRowId, PtzRequest req) {
        GbChannel c = channels.findById(channelRowId).orElseThrow(() -> BizException.notFound(
                Messages.get("platform.entity.gbChannel")));
        checkReadable(c);
        int speed = req.speed() == null ? 128 : req.speed();
        await(gb().ptz(c.getDeviceId(), c.getChannelId(), new GbPtz(req.action(), speed)));
    }

    /** 开放接口用：按通道编码找设备编码（同一通道编码出现在多台设备上时取数据权限内的第一个）。 */
    @Transactional(readOnly = true)
    public Optional<String> deviceOfChannel(String channelId) {
        DataScope scope = scopes.current();
        return channels.findByChannelId(channelId).stream()
                .filter(c -> devices.findByDeviceId(c.getDeviceId())
                        .map(d -> scope.allows(orgOf(c, d))).orElse(false))
                .map(GbChannel::getDeviceId)
                .findFirst();
    }

    // ======================= GbCredentials =======================

    @Override
    public Lookup lookup(String deviceId) {
        return credentials.get(deviceId, id -> devices.findByDeviceId(id)
                .map(d -> new Lookup(d.getStatus() == DeviceStatus.ACTIVE ? Status.ALLOWED : Status.DISABLED,
                        d.getPassword()))
                .orElseGet(Lookup::unknown));
    }

    void invalidateCredential(String deviceId) {
        credentials.invalidate(deviceId);
    }

    // ======================= 内部 =======================

    private void apply(GbDevice d, DeviceForm form) {
        d.setName(blankToNull(form.name()));
        d.setStatus(form.status() == null ? DeviceStatus.ACTIVE : form.status());
        d.setOrgId(form.orgId());
        d.setRemark(form.remark());
    }

    /** 设备或通道变了：凭据、终端目录（含绑定的车辆）失效。 */
    void changed(String deviceId, Collection<Long> vehicleIds) {
        credentials.invalidate(deviceId);
        DirectoryChanged.Builder b = DirectoryChanged.builder().terminal(deviceId);
        vehicleIds.forEach(b::vehicle);
        events.publishEvent(b.build());
    }

    private List<Long> boundVehicles(String deviceId) {
        return channels.findByDeviceIdOrderByChannelId(deviceId).stream().map(GbChannel::getVehicleId)
                .filter(Objects::nonNull).distinct().toList();
    }

    private void kick(String deviceId, String reason) {
        SessionRegistry registry = sessions.getIfAvailable();
        if (registry != null) {
            registry.disconnect(deviceId, reason);
        }
    }

    private GbSignaling gb() {
        GbSignaling s = signaling.getIfAvailable();
        if (s == null) {
            throw new BizException(PlatformError.COMMAND_UNAVAILABLE);
        }
        return s;
    }

    /** 等信令结果，把失败原样（不在线、超时、拒绝）抛给调用方。 */
    private static void await(CompletableFuture<?> f) {
        try {
            f.get(PTZ_TIMEOUT.toMillis() + 2000, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException(CommonError.COMMAND_TIMEOUT);
        } catch (TimeoutException e) {
            throw new BizException(CommonError.COMMAND_TIMEOUT);
        } catch (ExecutionException | CompletionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof BizException b) {
                throw b;
            }
            throw new BizException(CommonError.COMMAND_REJECTED, String.valueOf(cause == null ? e : cause.getMessage()));
        }
    }

    private GbDevice load(long id) {
        GbDevice d = devices.findById(id).orElseThrow(() -> BizException.notFound(
                Messages.get("platform.entity.gbDevice")));
        scopes.checkOrg(d.getOrgId());
        return d;
    }

    /** 能看就行（绑在自己能看的车上的设备也算） */
    private GbDevice loadReadable(long id) {
        GbDevice d = devices.findById(id).orElseThrow(() -> BizException.notFound(
                Messages.get("platform.entity.gbDevice")));
        DataScope scope = scopes.current();
        if (!scope.allows(d.getOrgId()) && boundVehicles(d.getDeviceId()).stream()
                .noneMatch(v -> vehicles.findOrgId(v).map(scope::allows).orElse(false))) {
            throw new BizException(CommonError.FORBIDDEN);
        }
        return d;
    }

    private void checkDevice(String deviceId) {
        GbDevice d = devices.findByDeviceId(deviceId).orElseThrow(() -> BizException.notFound(
                Messages.get("platform.entity.gbDevice")));
        scopes.checkOrg(d.getOrgId());
    }

    private void checkReadable(GbChannel c) {
        GbDevice d = devices.findByDeviceId(c.getDeviceId()).orElseThrow(() -> BizException.notFound(
                Messages.get("platform.entity.gbDevice")));
        if (!scopes.current().allows(orgOf(c, d))) {
            throw new BizException(CommonError.FORBIDDEN);
        }
    }

    /** 通道绑了车按车辆的组织，否则按设备的组织 */
    private Long orgOf(GbChannel c, GbDevice d) {
        if (c.getVehicleId() != null) {
            Optional<Long> org = vehicles.findOrgId(c.getVehicleId());
            if (org.isPresent()) {
                return org.get();
            }
        }
        return d.getOrgId();
    }

    private DeviceView view(GbDevice d) {
        boolean online = online(d.getDeviceId());
        return new DeviceView(d.getId(), d.getDeviceId(), d.getName(), d.getStatus(), d.getOrgId(), online,
                d.getTransport(), d.getGbVersion(), d.getRemoteAddress(), d.getUserAgent(), d.getManufacturer(),
                d.getModel(), d.getFirmware(), d.getChannelCount(), d.getPassword() != null, d.getRegisteredAt(),
                d.getLastOnlineAt(), d.getLastOfflineAt(), d.getRemark(), d.getCreatedAt());
    }

    private List<ChannelView> views(List<GbChannel> list) {
        Map<Long, Vehicle> vs = vehicles.findAllById(list.stream().map(GbChannel::getVehicleId)
                        .filter(Objects::nonNull).distinct().toList())
                .stream().collect(Collectors.toMap(Vehicle::getId, Function.identity()));
        Map<String, Boolean> onlineCache = new java.util.HashMap<>();
        return list.stream().map(c -> {
            boolean deviceOnline = onlineCache.computeIfAbsent(c.getDeviceId(), this::online);
            Vehicle v = c.getVehicleId() == null ? null : vs.get(c.getVehicleId());
            Integer ptzType = c.getPtzType();
            return new ChannelView(c.getId(), c.getDeviceId(), c.getChannelId(), c.getName(), c.getManufacturer(),
                    c.getModel(), c.getAddress(), deviceOnline && c.isStatusOn(), ptzType,
                    ptzType == null || ptzType == 1 || ptzType == 4, c.getLongitude(), c.getLatitude(),
                    c.getTypeCode(), c.getVehicleId(), v == null ? null : v.getPlateNo(), GbJson.read(c.getExtra()));
        }).toList();
    }

    private boolean online(String deviceId) {
        SessionRegistry r = sessions.getIfAvailable();
        return r != null && r.find(deviceId).map(DeviceSession::protocol)
                .filter(p -> p == io.github.xiaowuiot.vehicle.core.device.Protocol.GB28181).isPresent();
    }

    private static Specification<GbDevice> spec(DeviceQuery q, DataScope scope) {
        Specification<GbDevice> s = scope.spec("orgId");
        if (q == null) {
            return s;
        }
        return s.and(Specs.keyword(q.keyword(), "deviceId", "name", "manufacturer", "model"))
                .and(Specs.eq("orgId", q.orgId()))
                .and(Specs.eq("status", q.status()));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}

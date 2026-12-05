package io.github.xiaowuiot.vehicle.platform.fence;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.command.Area;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.geo.CoordinateSystem;
import io.github.xiaowuiot.vehicle.core.geo.GeoPoint;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.platform.PlatformProperties;
import io.github.xiaowuiot.vehicle.platform.command.CommandService;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.github.xiaowuiot.vehicle.platform.common.PlatformError;
import io.github.xiaowuiot.vehicle.platform.common.Schedule;
import io.github.xiaowuiot.vehicle.platform.common.Specs;
import io.github.xiaowuiot.vehicle.platform.common.TargetScope;
import io.github.xiaowuiot.vehicle.platform.security.DataScopeResolver;
import io.github.xiaowuiot.vehicle.platform.security.SecurityContexts;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 围栏管理：增删改查、下发到终端 / 从终端删除。改动在事务提交后通知报警规则重新编译。
 */
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class FenceService {

    /** 808 区域属性：进区域报警给平台、出区域报警给平台 */
    static final int AREA_ALARM_TO_PLATFORM = (1 << 3) | (1 << 5);
    /** 0x8600~0x8604 设置属性：1 追加（同 ID 的区域被覆盖） */
    static final int ACTION_APPEND = 1;
    private static final TypeReference<List<GeoPoint>> POINTS = new TypeReference<>() {
    };

    private final FenceRepository fences;
    private final DataScopeResolver scopes;
    private final AccessGuard guard;
    private final JsonMapper json;
    private final ApplicationEventPublisher events;
    private final ObjectProvider<FenceUsage> usages;
    private final CommandService commands;
    private final PlatformProperties props;

    /**
     * @param points     顶点：圆形 1 个中心点；矩形左上、右下；多边形顶点；路线拐点
     * @param coord      points 的坐标系，默认 WGS84；高德、腾讯地图上画的传 GCJ02
     * @param radius     圆形半径（米）
     * @param width      路线宽度（米）
     * @param maxSpeed   区域限速 km/h，0 不限（区域内超速规则未指定限速时用它，下发终端时也带上）
     * @param ownerOrgId 所属组织，默认当前用户的组织
     */
    public record FenceForm(@NotBlank @Size(max = 64) String name,
                            @NotNull FenceShape shape,
                            @NotEmpty @Size(max = FenceGeometry.MAX_POINTS) List<@NotNull GeoPoint> points,
                            CoordinateSystem coord,
                            @PositiveOrZero Double radius,
                            @PositiveOrZero Double width,
                            @Min(0) @Max(300) Integer maxSpeed,
                            @Schema(description = "绑定的组织（含下级），和车辆都为空表示不限车辆") Set<Long> orgIds,
                            @Schema(description = "绑定的车辆") Set<Long> vehicleIds,
                            @Valid Schedule schedule,
                            Boolean enabled,
                            Long ownerOrgId,
                            @Size(max = 255) String remark) {
    }

    public record FenceView(long id, String name, FenceShape shape, List<GeoPoint> points, CoordinateSystem coord,
                            double radius, double width, int maxSpeed, Set<Long> orgIds, Set<Long> vehicleIds,
                            Schedule schedule, boolean enabled, long terminalAreaId, long ownerOrgId, String remark,
                            String createdBy, Instant createdAt, Instant updatedAt) {
    }

    public record FenceQuery(String keyword, FenceShape shape, Boolean enabled, CoordinateSystem coord) {
    }

    /**
     * @param commandId 指令记录 ID（异步下发，结果在指令记录里看）；下发不了时为空
     * @param error     下发不了的原因
     */
    public record DownloadResult(long vehicleId, Long commandId, String error) {
    }

    @Transactional(readOnly = true)
    public PageResult<FenceView> page(FenceQuery q, PageQuery page) {
        Specification<Fence> spec = scopes.current().<Fence>spec("ownerOrgId")
                .and(Specs.keyword(q.keyword(), "name"))
                .and(Specs.eq("shape", q.shape()))
                .and(Specs.eq("enabled", q.enabled()));
        CoordinateSystem cs = q.coord() == null ? CoordinateSystem.WGS84 : q.coord();
        return PageQuery.result(fences.findAll(spec, page.pageable(Sort.by(Sort.Direction.DESC, "id"))),
                f -> view(f, cs));
    }

    @Transactional(readOnly = true)
    public FenceView get(long id, CoordinateSystem coord) {
        return view(load(id), coord == null ? CoordinateSystem.WGS84 : coord);
    }

    @Transactional
    public long create(FenceForm form) {
        Fence f = new Fence();
        f.setTerminalAreaId(fences.maxTerminalAreaId() + 1);
        f.setCreatedBy(SecurityContexts.operatorName());
        apply(f, form);
        long id = fences.save(f).getId();
        events.publishEvent(new FencesChanged(id));
        return id;
    }

    @Transactional
    public void update(long id, FenceForm form) {
        Fence f = load(id);
        apply(f, form);
        events.publishEvent(new FencesChanged(id));
    }

    @Transactional
    public void setEnabled(long id, boolean enabled) {
        Fence f = load(id);
        f.setEnabled(enabled);
        events.publishEvent(new FencesChanged(id));
    }

    @Transactional
    public void delete(long id) {
        Fence f = load(id);
        FenceUsage usage = usages.getIfAvailable();
        List<String> rules = usage == null ? List.of() : usage.referencedBy(id);
        if (!rules.isEmpty()) {
            throw BizException.i18n(PlatformError.FENCE_IN_USE, "platform.fence.inUse",
                    String.join(Messages.isChinese() ? "、" : ", ", rules));
        }
        fences.delete(f);
        events.publishEvent(new FencesChanged(id));
    }

    /** 下发到车辆的主终端（0x8600~0x8606），异步，结果见指令记录。 */
    public List<DownloadResult> download(long id, List<Long> vehicleIds) {
        Fence f = load(id);
        List<GeoPoint> points = points(f.getPoints());
        int radius = (int) Math.round(f.getShape() == FenceShape.ROUTE ? f.getWidth() : f.getRadius());
        Area area = new Area(f.getTerminalAreaId(), AREA_ALARM_TO_PLATFORM, points, radius, f.getMaxSpeed(),
                null, null, f.getName());
        return send(vehicleIds, new DeviceCommand.SetAreas(f.getShape().areaKind(), ACTION_APPEND, List.of(area)));
    }

    /** 从车辆终端上删除这个区域。 */
    public List<DownloadResult> removeFromTerminals(long id, List<Long> vehicleIds) {
        Fence f = load(id);
        return send(vehicleIds, new DeviceCommand.DeleteAreas(f.getShape().areaKind(), List.of(f.getTerminalAreaId())));
    }

    private List<DownloadResult> send(List<Long> vehicleIds, DeviceCommand command) {
        int timeout = (int) props.getFence().getCommandTimeout().toSeconds();
        List<DownloadResult> results = new ArrayList<>(vehicleIds.size());
        for (Long vehicleId : vehicleIds.stream().distinct().toList()) {
            try {
                var view = commands.send(new CommandService.SendRequest(null, vehicleId, command, timeout, true));
                results.add(new DownloadResult(vehicleId, view.id(), null));
            } catch (BizException e) {
                results.add(new DownloadResult(vehicleId, null, e.getMessage()));
            }
        }
        return results;
    }

    // ---------------- 给规则编译用 ----------------

    public CompiledFence compile(Fence f, TargetScope scope) {
        FenceGeometry geometry = FenceGeometry.of(f.getShape(), points(f.getPoints()), f.getRadius(), f.getWidth());
        return new CompiledFence(f.getId(), f.getName(), f.getShape(), geometry, schedule(f.getSchedule()), scope,
                f.getMaxSpeed());
    }

    public List<GeoPoint> points(String text) {
        try {
            return text == null || text.isBlank() ? List.of() : json.readValue(text, POINTS);
        } catch (JacksonException e) {
            throw BizException.i18n(PlatformError.FENCE_INVALID, "platform.fence.corrupt");
        }
    }

    public Schedule schedule(String text) {
        if (text == null || text.isBlank()) {
            return Schedule.ALWAYS;
        }
        try {
            return json.readValue(text, Schedule.class);
        } catch (JacksonException e) {
            return Schedule.ALWAYS;
        }
    }

    // ---------------- 内部 ----------------

    private void apply(Fence f, FenceForm form) {
        CoordinateSystem cs = form.coord() == null ? CoordinateSystem.WGS84 : form.coord();
        List<GeoPoint> wgs = form.points().stream().map(p -> cs.convert(p, CoordinateSystem.WGS84)).toList();
        double radius = form.radius() == null ? 0 : form.radius();
        double width = form.width() == null ? 0 : form.width();
        // 先按形状校验一遍，非法图形不落库
        FenceGeometry.of(form.shape(), wgs, radius, width);
        long owner = form.ownerOrgId() != null ? form.ownerOrgId()
                : f.getOwnerOrgId() != null ? f.getOwnerOrgId() : SecurityContexts.requirePrincipal().orgId();
        scopes.checkOrg(owner);
        Set<Long> orgIds = form.orgIds() == null ? Set.of() : Set.copyOf(form.orgIds());
        Set<Long> vehicleIds = form.vehicleIds() == null ? Set.of() : Set.copyOf(form.vehicleIds());
        orgIds.forEach(scopes::checkOrg);
        vehicleIds.forEach(guard::checkVehicle);
        f.setName(form.name().trim());
        f.setShape(form.shape());
        f.setPoints(json.writeValueAsString(wgs));
        f.setRadius(form.shape() == FenceShape.CIRCLE ? radius : 0);
        f.setWidth(form.shape() == FenceShape.ROUTE ? width : 0);
        f.setMaxSpeed(form.maxSpeed() == null ? 0 : form.maxSpeed());
        f.setOrgIds(orgIds);
        f.setVehicleIds(vehicleIds);
        f.setSchedule(form.schedule() == null || form.schedule().always() ? null
                : json.writeValueAsString(form.schedule()));
        f.setEnabled(form.enabled() == null || form.enabled());
        f.setOwnerOrgId(owner);
        f.setRemark(form.remark());
    }

    private Fence load(long id) {
        Fence f = fences.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("platform.entity.fence")));
        scopes.checkOrg(f.getOwnerOrgId());
        return f;
    }

    private FenceView view(Fence f, CoordinateSystem cs) {
        List<GeoPoint> pts = points(f.getPoints()).stream().map(p -> CoordinateSystem.WGS84.convert(p, cs)).toList();
        return new FenceView(f.getId(), f.getName(), f.getShape(), pts, cs, f.getRadius(), f.getWidth(),
                f.getMaxSpeed(), f.getOrgIds(), f.getVehicleIds(), schedule(f.getSchedule()), f.isEnabled(),
                f.getTerminalAreaId(), f.getOwnerOrgId(), f.getRemark(), f.getCreatedBy(), f.getCreatedAt(),
                f.getUpdatedAt());
    }
}

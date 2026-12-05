package io.github.xiaowuiot.vehicle.platform.vehicle;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.common.DataScope;
import io.github.xiaowuiot.vehicle.platform.common.Forms;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.github.xiaowuiot.vehicle.platform.common.PlatformError;
import io.github.xiaowuiot.vehicle.platform.common.Specs;
import io.github.xiaowuiot.vehicle.platform.device.DirectoryChanged;
import io.github.xiaowuiot.vehicle.platform.device.Terminal;
import io.github.xiaowuiot.vehicle.platform.device.TerminalRepository;
import io.github.xiaowuiot.vehicle.platform.org.OrgHierarchy;
import io.github.xiaowuiot.vehicle.platform.org.OrgNames;
import io.github.xiaowuiot.vehicle.platform.org.OrganizationRepository;
import io.github.xiaowuiot.vehicle.platform.security.DataScopeResolver;
import io.github.xiaowuiot.vehicle.platform.tabular.ImportResult;
import io.github.xiaowuiot.vehicle.platform.tabular.ImportRow;
import io.github.xiaowuiot.vehicle.platform.tabular.TabularExport;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * 车辆档案。改车牌、VIN、组织会通知终端目录失效（事件里的车牌、组织都来自目录）。
 */
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class VehicleService {

    static final int EXPORT_BATCH = 1000;

    private final VehicleRepository vehicles;
    private final TerminalRepository terminals;
    private final OrganizationRepository orgs;
    private final OrgHierarchy hierarchy;
    private final DataScopeResolver scopes;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate tx;
    private final Validator validator;

    public record VehicleForm(@NotBlank @Size(max = 16) String plateNo,
                              @NotNull @Min(0) @Max(99) Integer plateColor,
                              @Size(max = 32) @Pattern(regexp = "[A-HJ-NPR-Z0-9]*", message = "{platform.validation.vin}") String vin,
                              @Size(max = 32) String vehicleType,
                              @Size(max = 32) @Pattern(regexp = "[A-Z0-9_]*", message = "{platform.validation.icon}") String icon,
                              @NotNull Long orgId,
                              @Size(max = 255) String remark) {
    }

    public record VehicleView(long id, String plateNo, int plateColor, String vin, String vehicleType, String icon,
                              long orgId, String remark, Instant createdAt, List<String> terminalIds) {
    }

    /**
     * @param orgId    组织（含下级）
     * @param keyword  车牌或 VIN
     */
    public record VehicleQuery(String keyword, Long orgId, String vehicleType) {
    }

    @Transactional(readOnly = true)
    public PageResult<VehicleView> page(VehicleQuery q, PageQuery page) {
        var result = vehicles.findAll(spec(q, scopes.current()), page.pageable());
        Map<Long, List<String>> bound = boundTerminals(result.getContent().stream().map(Vehicle::getId).toList());
        return PageQuery.result(result, v -> view(v, bound.getOrDefault(v.getId(), List.of())));
    }

    @Transactional(readOnly = true)
    public VehicleView get(long id) {
        Vehicle v = load(id);
        return view(v, terminals.findByVehicleId(id).stream().map(Terminal::getTerminalId).toList());
    }

    @Transactional
    public long create(VehicleForm form) {
        scopes.checkOrg(form.orgId());
        Vehicle v = new Vehicle();
        apply(v, form);
        Vehicle saved = vehicles.save(v);
        events.publishEvent(DirectoryChanged.builder().vehicle(saved.getId())
                .plate(saved.getPlateNo(), saved.getPlateColor()).vin(saved.getVin()).build());
        return saved.getId();
    }

    @Transactional
    public void update(long id, VehicleForm form) {
        Vehicle v = load(id);
        scopes.checkOrg(form.orgId());
        var changed = DirectoryChanged.builder().vehicle(id).plate(v.getPlateNo(), v.getPlateColor()).vin(v.getVin());
        apply(v, form);
        changed.plate(v.getPlateNo(), v.getPlateColor()).vin(v.getVin())
                .terminals(terminals.findByVehicleId(id).stream().map(Terminal::getTerminalId).toList());
        events.publishEvent(changed.build());
    }

    /** 删除车辆：绑定的终端自动解绑（终端档案保留）。 */
    @Transactional
    public void delete(long id) {
        Vehicle v = load(id);
        List<Terminal> bound = terminals.findByVehicleId(id);
        bound.forEach(t -> {
            t.setVehicleId(null);
            t.setPrimaryTerminal(false);
        });
        vehicles.delete(v);
        events.publishEvent(DirectoryChanged.builder().vehicle(id).plate(v.getPlateNo(), v.getPlateColor())
                .vin(v.getVin()).terminals(bound.stream().map(Terminal::getTerminalId).toList()).build());
    }

    // ---------------- 导入导出 ----------------

    /** 按车牌 + 颜色匹配：已存在的更新，不存在的新建。每行一个事务，互不影响。 */
    public ImportResult.Outcome importRow(ImportRow row, OrgNames orgNames, long defaultOrgId) {
        String plate = Vehicle.normalizePlate(row.require("platform.col.plateNo"));
        Integer color = row.getInt("platform.col.plateColor");
        VehicleForm form = new VehicleForm(plate, color == null ? 2 : color, upper(row.get("VIN")), row.get("platform.col.vehicleType"), null,
                orgNames.resolve(row.get("platform.col.org"), defaultOrgId), row.get("platform.col.remark"));
        Forms.validate(validator, form);
        return tx.execute(s -> vehicles.findByPlateNoAndPlateColor(form.plateNo(), form.plateColor())
                .map(existing -> {
                    update(existing.getId(), form);
                    return ImportResult.Outcome.UPDATED;
                })
                .orElseGet(() -> {
                    create(form);
                    return ImportResult.Outcome.CREATED;
                }));
    }

    public List<TabularExport.Column<Vehicle>> exportColumns(OrgNames orgNames) {
        return List.of(
                TabularExport.column("platform.col.plateNo", Vehicle::getPlateNo),
                TabularExport.column("platform.col.plateColor", Vehicle::getPlateColor),
                TabularExport.column("VIN", Vehicle::getVin),
                TabularExport.column("platform.col.vehicleType", Vehicle::getVehicleType),
                TabularExport.column("platform.col.org", v -> orgNames.name(v.getOrgId())),
                TabularExport.column("platform.col.remark", Vehicle::getRemark),
                TabularExport.column("platform.col.createdAt", Vehicle::getCreatedAt));
    }

    /** 导出数据源：键集分页，每批一个短的只读查询。数据范围在请求线程里先算好传进来。 */
    public Consumer<Consumer<Vehicle>> exportSource(VehicleQuery q, DataScope scope) {
        Specification<Vehicle> base = spec(q, scope);
        return TabularExport.keyset(cursor -> vehicles.findAll(base.and(Specs.idAfter(cursor)),
                PageRequest.of(0, EXPORT_BATCH, Sort.by("id"))).getContent(), Vehicle::getId);
    }

    public OrgNames orgNames() {
        return OrgNames.load(orgs, scopes.current());
    }

    // ---------------- 内部 ----------------

    private Specification<Vehicle> spec(VehicleQuery q, DataScope scope) {
        Specification<Vehicle> spec = scope.<Vehicle>spec("orgId")
                .and(Specs.keyword(q.keyword(), "plateNo", "vin"))
                .and(Specs.eq("vehicleType", q.vehicleType()));
        if (q.orgId() != null) {
            spec = spec.and(Specs.in("orgId", hierarchy.subtree(q.orgId())));
        }
        return spec;
    }

    private Vehicle load(long id) {
        Vehicle v = vehicles.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("platform.entity.vehicle")));
        scopes.checkOrg(v.getOrgId());
        return v;
    }

    private void apply(Vehicle v, VehicleForm form) {
        String plate = Vehicle.normalizePlate(form.plateNo());
        vehicles.findByPlateNoAndPlateColor(plate, form.plateColor())
                .filter(other -> !Objects.equals(other.getId(), v.getId()))
                .ifPresent(other -> {
                    throw new BizException(PlatformError.PLATE_EXISTS);
                });
        String vin = upper(form.vin());
        if (vin != null) {
            vehicles.findByVin(vin).filter(other -> !Objects.equals(other.getId(), v.getId()))
                    .ifPresent(other -> {
                        throw new BizException(PlatformError.VIN_EXISTS);
                    });
        }
        v.setPlateNo(plate);
        v.setPlateColor(form.plateColor());
        v.setVin(vin);
        v.setVehicleType(form.vehicleType());
        v.setIcon(form.icon() == null || form.icon().isBlank() ? null : form.icon());
        v.setOrgId(form.orgId());
        v.setRemark(form.remark());
    }

    private Map<Long, List<String>> boundTerminals(Collection<Long> vehicleIds) {
        if (vehicleIds.isEmpty()) {
            return Map.of();
        }
        return terminals.findByVehicleIdIn(vehicleIds).stream().collect(Collectors.groupingBy(Terminal::getVehicleId,
                Collectors.mapping(Terminal::getTerminalId, Collectors.toList())));
    }

    private static VehicleView view(Vehicle v, List<String> terminalIds) {
        return new VehicleView(v.getId(), v.getPlateNo(), v.getPlateColor(), v.getVin(), v.getVehicleType(),
                v.getIcon(), v.getOrgId(), v.getRemark(), v.getCreatedAt(), terminalIds);
    }

    private static String upper(String s) {
        return s == null || s.isBlank() ? null : s.trim().toUpperCase(Locale.ROOT);
    }
}

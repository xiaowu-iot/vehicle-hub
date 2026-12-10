package io.github.xiaowuiot.vehicle.platform.device;

import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.Protocol;
import io.github.xiaowuiot.vehicle.core.device.SessionRegistry;
import io.github.xiaowuiot.vehicle.core.video.VideoChannel;
import io.github.xiaowuiot.vehicle.platform.common.DataScope;
import io.github.xiaowuiot.vehicle.platform.common.Forms;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.github.xiaowuiot.vehicle.platform.common.PlatformError;
import io.github.xiaowuiot.vehicle.platform.common.Specs;
import io.github.xiaowuiot.vehicle.platform.org.OrgHierarchy;
import io.github.xiaowuiot.vehicle.platform.org.OrgNames;
import io.github.xiaowuiot.vehicle.platform.org.OrganizationRepository;
import io.github.xiaowuiot.vehicle.platform.security.DataScopeResolver;
import io.github.xiaowuiot.vehicle.platform.tabular.ImportResult;
import io.github.xiaowuiot.vehicle.platform.tabular.ImportRow;
import io.github.xiaowuiot.vehicle.platform.tabular.TabularExport;
import io.github.xiaowuiot.vehicle.platform.vehicle.Vehicle;
import io.github.xiaowuiot.vehicle.platform.vehicle.VehicleRepository;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 终端档案、终端与车辆绑定。停用、删除、重置鉴权码后主动断开在线连接，让终端按新档案重新接入。
 */
@Slf4j
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class TerminalService {

    private final TerminalRepository terminals;
    private final VehicleRepository vehicles;
    private final SimCardRepository sims;
    private final TerminalModelRepository models;
    private final OrganizationRepository orgs;
    private final OrgHierarchy hierarchy;
    private final DataScopeResolver scopes;
    private final ApplicationEventPublisher events;
    private final ObjectProvider<SessionRegistry> sessions;
    private final TransactionTemplate tx;
    private final Validator validator;

    public record TerminalForm(@NotBlank @Size(max = 32) @Pattern(regexp = "[0-9A-Za-z]+", message = "{platform.validation.alnum}") String terminalId,
                               Protocol protocol,
                               @Size(max = 16) String protocolVersion,
                               @Size(max = 16) @Pattern(regexp = "[A-Z]*", message = "{platform.validation.dialect}") String safetyDialect,
                               @Size(max = 32) String deviceNo,
                               @Size(max = 32) String makerId,
                               @Size(max = 32) String imei,
                               @Size(max = 64) String firmwareVersion,
                               Long modelId,
                               Long simCardId,
                               DeviceStatus status,
                               @NotNull Long orgId,
                               @Size(max = 255) String remark,
                               @Min(0) @Max(64) Integer videoChannels,
                               @Size(max = VideoChannel.MAX_COUNT) List<VideoChannel> videoChannelList) {

        /** 导入表格不带的字段沿用档案里原来的值，避免重新导入把页面上配好的清掉 */
        TerminalForm keep(Terminal t) {
            boolean ownChannels = videoChannels != null || videoChannelList != null;
            return new TerminalForm(terminalId, protocol, protocolVersion,
                    safetyDialect != null ? safetyDialect : t.getSafetyDialect(), deviceNo, makerId, imei, firmwareVersion,
                    modelId, simCardId, status, orgId, remark,
                    ownChannels ? videoChannels : t.getVideoChannels(),
                    ownChannels ? videoChannelList : VideoChannel.parse(t.getVideoChannelList()));
        }
    }

    /**
     * @param videoChannels         终端自己配的通道数，为空表示按型号
     * @param videoChannelList      终端自己配的通道列表（只配了数量的老数据按 1~N 给出），为空表示按型号
     * @param resolvedVideoChannels 实际生效的通道数
     * @param resolvedChannels      实际生效的通道列表：终端自己配的优先，其次型号；都没配为空（页面按 1~4 路）
     */
    public record TerminalView(long id, String terminalId, Protocol protocol, String protocolVersion,
                               String safetyDialect, String deviceNo, String makerId, String imei, String firmwareVersion, Long modelId, Long simCardId,
                               String simNo, DeviceStatus status, long orgId, Long vehicleId, String plateNo,
                               boolean primaryTerminal, boolean authorized, Instant registeredAt, String remark,
                               Instant createdAt, Integer videoChannels, List<VideoChannel> videoChannelList,
                               Integer resolvedVideoChannels, List<VideoChannel> resolvedChannels) {
    }

    /**
     * @param bound true 只看已绑车的，false 只看未绑车的
     */
    public record TerminalQuery(String keyword, Long orgId, DeviceStatus status, Long modelId, Protocol protocol,
                                Boolean bound, Long vehicleId) {
    }

    public record BindRequest(@NotNull Long vehicleId, Boolean primary) {
    }

    @Transactional(readOnly = true)
    public PageResult<TerminalView> page(TerminalQuery q, PageQuery page) {
        var result = terminals.findAll(spec(q, scopes.current()), page.pageable());
        Lookups lookups = lookups(result.getContent());
        return PageQuery.result(result, t -> view(t, lookups));
    }

    @Transactional(readOnly = true)
    public TerminalView get(long id) {
        Terminal t = load(id);
        return view(t, lookups(List.of(t)));
    }

    @Transactional
    public long create(TerminalForm form) {
        scopes.checkOrg(form.orgId());
        if (terminals.existsByTerminalId(form.terminalId())) {
            throw new BizException(PlatformError.TERMINAL_EXISTS);
        }
        Terminal t = new Terminal();
        t.setTerminalId(form.terminalId());
        apply(t, form);
        Terminal saved = terminals.save(t);
        events.publishEvent(DirectoryChanged.builder().terminal(saved.getTerminalId()).build());
        return saved.getId();
    }

    @Transactional
    public void update(long id, TerminalForm form) {
        Terminal t = load(id);
        scopes.checkOrg(form.orgId());
        if (!t.getTerminalId().equals(form.terminalId())) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "platform.terminal.idImmutable");
        }
        DeviceStatus before = t.getStatus();
        apply(t, form);
        events.publishEvent(DirectoryChanged.builder().terminal(t.getTerminalId()).vehicle(t.getVehicleId()).build());
        if (before == DeviceStatus.ACTIVE && t.getStatus() != DeviceStatus.ACTIVE) {
            disconnectAfterCommit(t.getTerminalId(), "终端已停用");
        }
    }

    @Transactional
    public void delete(long id) {
        Terminal t = load(id);
        terminals.delete(t);
        events.publishEvent(DirectoryChanged.builder().terminal(t.getTerminalId()).vehicle(t.getVehicleId()).build());
        disconnectAfterCommit(t.getTerminalId(), "终端档案已删除");
    }

    /** 绑定到车辆；已绑别的车要先解绑。车辆还没有主终端时自动设为主终端。 */
    @Transactional
    public void bind(long id, BindRequest req) {
        Terminal t = load(id);
        if (t.getVehicleId() != null && !t.getVehicleId().equals(req.vehicleId())) {
            throw new BizException(PlatformError.TERMINAL_BOUND);
        }
        Vehicle v = vehicles.findById(req.vehicleId()).orElseThrow(() -> BizException.notFound(Messages.get("platform.entity.vehicle")));
        scopes.checkOrg(v.getOrgId());
        var others = terminals.findByVehicleId(v.getId()).stream().filter(o -> !o.getId().equals(t.getId())).toList();
        boolean primary = Boolean.TRUE.equals(req.primary()) || others.stream().noneMatch(Terminal::isPrimaryTerminal);
        if (primary) {
            others.forEach(o -> o.setPrimaryTerminal(false));
        }
        t.setVehicleId(v.getId());
        t.setPrimaryTerminal(primary);
        events.publishEvent(DirectoryChanged.builder().terminal(t.getTerminalId()).vehicle(v.getId())
                .terminals(others.stream().map(Terminal::getTerminalId).toList())
                .plate(v.getPlateNo(), v.getPlateColor()).vin(v.getVin()).build());
    }

    @Transactional
    public void unbind(long id) {
        Terminal t = load(id);
        Long vehicleId = t.getVehicleId();
        if (vehicleId == null) {
            return;
        }
        boolean wasPrimary = t.isPrimaryTerminal();
        t.setVehicleId(null);
        t.setPrimaryTerminal(false);
        var changed = DirectoryChanged.builder().terminal(t.getTerminalId()).vehicle(vehicleId);
        // 解绑的是主终端时，把剩下的一台提为主终端；解绑副终端不能动主终端，否则一辆车会有两台主终端
        var remaining = terminals.findByVehicleId(vehicleId).stream()
                .filter(o -> !o.getId().equals(t.getId())).toList();
        if (wasPrimary || remaining.stream().noneMatch(Terminal::isPrimaryTerminal)) {
            remaining.stream().findFirst().ifPresent(next -> {
                next.setPrimaryTerminal(true);
                changed.terminal(next.getTerminalId());
            });
        }
        vehicles.findById(vehicleId).ifPresent(v -> changed.plate(v.getPlateNo(), v.getPlateColor()).vin(v.getVin()));
        events.publishEvent(changed.build());
    }

    /** 清掉鉴权码：终端需要重新注册（换了设备、鉴权码泄露时用）。 */
    @Transactional
    public void resetAuth(long id) {
        Terminal t = load(id);
        t.setAuthCode(null);
        events.publishEvent(DirectoryChanged.builder().terminal(t.getTerminalId()).build());
        disconnectAfterCommit(t.getTerminalId(), "鉴权码已重置");
    }

    // ---------------- 导入导出 ----------------

    public ImportResult.Outcome importRow(ImportRow row, OrgNames orgNames, long defaultOrgId) {
        String terminalId = row.require("platform.col.terminalNo");
        Long simId = Optional.ofNullable(row.get("platform.col.simNo")).map(no -> sims.findByMsisdn(no)
                .orElseThrow(() -> BizException.i18n(CommonError.BAD_REQUEST, "platform.terminal.simNotFoundNo", no)).getId()).orElse(null);
        Long modelId = row.get("platform.col.manufacturer") != null && row.get("platform.col.model") != null
                ? models.findByMakerAndModel(row.get("platform.col.manufacturer"), row.get("platform.col.model"))
                .orElseThrow(() -> BizException.i18n(CommonError.BAD_REQUEST, "platform.terminal.modelNotFoundNamed",
                        row.get("platform.col.manufacturer") + " " + row.get("platform.col.model"))).getId()
                : null;
        TerminalForm form = Forms.validate(validator, new TerminalForm(terminalId,
                Optional.ofNullable(row.get("platform.col.protocol")).map(p -> Protocol.valueOf(p.toUpperCase(Locale.ROOT))).orElse(Protocol.JT808),
                row.get("platform.col.protocolVersion"), null, row.get("platform.col.terminalId"), null, row.get("IMEI"), row.get("platform.col.firmwareVersion"), modelId, simId,
                Optional.ofNullable(row.get("platform.col.status")).map(DeviceStatus::valueOf).orElse(DeviceStatus.ACTIVE),
                orgNames.resolve(row.get("platform.col.org"), defaultOrgId), row.get("platform.col.remark"), null, null));
        String plate = Vehicle.normalizePlate(row.get("platform.col.boundPlate"));
        return tx.execute(s -> {
            Optional<Terminal> existing = terminals.findByTerminalId(terminalId);
            long id;
            if (existing.isPresent()) {
                id = existing.get().getId();
                update(id, form.keep(existing.get()));
            } else {
                id = create(form);
            }
            if (plate != null) {
                Vehicle v = vehicles.findFirstByPlateNoOrderByIdAsc(plate)
                        .orElseThrow(() -> BizException.i18n(CommonError.BAD_REQUEST, "platform.terminal.vehicleNotFoundPlate", plate));
                bind(id, new BindRequest(v.getId(), null));
            }
            return existing.isPresent() ? ImportResult.Outcome.UPDATED : ImportResult.Outcome.CREATED;
        });
    }

    /**
     * 导出：车牌按批预取（每批终端查一次车辆），避免逐行查库。
     */
    public TabularExport.Plan<Terminal> exportPlan(TerminalQuery q, DataScope scope, OrgNames orgNames) {
        Map<Long, String> plates = new HashMap<>();
        Specification<Terminal> base = spec(q, scope);
        Consumer<Consumer<Terminal>> source = TabularExport.keyset(cursor -> {
            var batch = terminals.findAll(base.and(Specs.idAfter(cursor)), PageRequest.of(0, 1000, Sort.by("id"))).getContent();
            plates.clear();
            plates.putAll(lookups(batch).plates());
            return batch;
        }, Terminal::getId);
        return new TabularExport.Plan<>(exportColumns(orgNames, plates), source);
    }

    private List<TabularExport.Column<Terminal>> exportColumns(OrgNames orgNames, Map<Long, String> plates) {
        Map<Long, String> simNos = sims.findAll().stream().filter(s -> s.getMsisdn() != null)
                .collect(Collectors.toMap(SimCard::getId, SimCard::getMsisdn));
        Map<Long, TerminalModel> modelMap = models.findAll().stream()
                .collect(Collectors.toMap(TerminalModel::getId, Function.identity()));
        return List.of(
                TabularExport.column("platform.col.terminalNo", Terminal::getTerminalId),
                TabularExport.column("platform.col.protocol", Terminal::getProtocol),
                TabularExport.column("platform.col.protocolVersion", Terminal::getProtocolVersion),
                TabularExport.column("platform.col.terminalId", Terminal::getDeviceNo),
                TabularExport.column("IMEI", Terminal::getImei),
                TabularExport.column("platform.col.firmwareVersion", Terminal::getFirmwareVersion),
                TabularExport.column("platform.col.manufacturer", t -> Optional.ofNullable(modelMap.get(t.getModelId())).map(TerminalModel::getMaker).orElse(null)),
                TabularExport.column("platform.col.model", t -> Optional.ofNullable(modelMap.get(t.getModelId())).map(TerminalModel::getModel).orElse(null)),
                TabularExport.column("platform.col.simNo", t -> simNos.get(t.getSimCardId())),
                TabularExport.column("platform.col.org", t -> orgNames.name(t.getOrgId())),
                TabularExport.column("platform.col.boundPlate", t -> plates.get(t.getVehicleId())),
                TabularExport.column("platform.col.status", Terminal::getStatus),
                TabularExport.column("platform.col.registeredAt", Terminal::getRegisteredAt),
                TabularExport.column("platform.col.remark", Terminal::getRemark));
    }

    public OrgNames orgNames() {
        return OrgNames.load(orgs, scopes.current());
    }

    // ---------------- 内部 ----------------

    private Specification<Terminal> spec(TerminalQuery q, DataScope scope) {
        Specification<Terminal> spec = scope.<Terminal>spec("orgId")
                .and(Specs.keyword(q.keyword(), "terminalId", "imei", "deviceNo"))
                .and(Specs.eq("status", q.status()))
                .and(Specs.eq("modelId", q.modelId()))
                .and(Specs.eq("protocol", q.protocol()))
                .and(Specs.eq("vehicleId", q.vehicleId()))
                .and(Specs.isNull("vehicleId", q.bound() == null ? null : !q.bound()));
        if (q.orgId() != null) {
            spec = spec.and(Specs.in("orgId", hierarchy.subtree(q.orgId())));
        }
        return spec;
    }

    private Terminal load(long id) {
        Terminal t = terminals.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("platform.entity.terminal")));
        scopes.checkOrg(t.getOrgId());
        return t;
    }

    private void apply(Terminal t, TerminalForm form) {
        if (form.modelId() != null && !models.existsById(form.modelId())) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "platform.terminal.modelNotFound");
        }
        if (form.simCardId() != null) {
            SimCard sim = sims.findById(form.simCardId()).orElseThrow(() -> BizException.i18n(CommonError.BAD_REQUEST, "platform.terminal.simNotFound"));
            scopes.checkOrg(sim.getOrgId());
        }
        t.setProtocol(form.protocol() == null ? Protocol.JT808 : form.protocol());
        t.setProtocolVersion(form.protocolVersion());
        t.setSafetyDialect(form.safetyDialect() == null || form.safetyDialect().isBlank() ? null : form.safetyDialect());
        t.setDeviceNo(form.deviceNo());
        if (form.makerId() != null) {
            t.setMakerId(form.makerId());
        }
        t.setImei(form.imei());
        t.setFirmwareVersion(form.firmwareVersion());
        t.setModelId(form.modelId());
        TerminalChannels.apply(form.videoChannels(), form.videoChannelList(), t::setVideoChannels, t::setVideoChannelList);
        t.setSimCardId(form.simCardId());
        t.setStatus(form.status() == null ? DeviceStatus.ACTIVE : form.status());
        t.setOrgId(form.orgId());
        t.setRemark(form.remark());
    }

    /** 事务提交后再断开：断开后终端立刻重连，必须能读到新档案。 */
    private void disconnectAfterCommit(String terminalId, String reason) {
        SessionRegistry registry = sessions.getIfAvailable();
        if (registry == null) {
            return;
        }
        Runnable action = () -> {
            try {
                if (registry.disconnect(terminalId, reason)) {
                    log.info("终端 {} 已断开：{}", terminalId, reason);
                }
            } catch (RuntimeException e) {
                log.warn("断开终端 {} 失败：{}", terminalId, e.toString());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    private record Lookups(Map<Long, String> plates, Map<Long, String> simNos, Map<Long, TerminalModel> models) {
    }

    private Lookups lookups(Collection<Terminal> ts) {
        var vehicleIds = ts.stream().map(Terminal::getVehicleId).filter(Objects::nonNull).distinct().toList();
        var simIds = ts.stream().map(Terminal::getSimCardId).filter(Objects::nonNull).distinct().toList();
        Map<Long, String> plates = vehicles.findAllById(vehicleIds).stream()
                .collect(Collectors.toMap(Vehicle::getId, Vehicle::getPlateNo));
        Map<Long, String> simNos = sims.findAllById(simIds).stream().filter(s -> s.getMsisdn() != null)
                .collect(Collectors.toMap(SimCard::getId, SimCard::getMsisdn));
        var modelIds = ts.stream().map(Terminal::getModelId).filter(Objects::nonNull).distinct().toList();
        Map<Long, TerminalModel> modelById = models.findAllById(modelIds).stream()
                .collect(Collectors.toMap(TerminalModel::getId, Function.identity()));
        return new Lookups(plates, simNos, modelById);
    }

    private static TerminalView view(Terminal t, Lookups l) {
        List<VideoChannel> own = TerminalChannels.ofTerminal(t);
        List<VideoChannel> resolved = TerminalChannels.resolve(t,
                t.getModelId() == null ? null : l.models().get(t.getModelId()));
        return new TerminalView(t.getId(), t.getTerminalId(), t.getProtocol(), t.getProtocolVersion(),
                t.getSafetyDialect(), t.getDeviceNo(), t.getMakerId(), t.getImei(), t.getFirmwareVersion(), t.getModelId(), t.getSimCardId(),
                l.simNos().get(t.getSimCardId()), t.getStatus(), t.getOrgId(), t.getVehicleId(),
                l.plates().get(t.getVehicleId()), t.isPrimaryTerminal(), t.getAuthCode() != null,
                t.getRegisteredAt(), t.getRemark(), t.getCreatedAt(), own == null ? null : own.size(), own,
                resolved == null ? null : resolved.size(), resolved);
    }
}

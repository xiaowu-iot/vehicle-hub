package io.github.xiaowuiot.vehicle.platform.device;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.Protocol;
import io.github.xiaowuiot.vehicle.platform.common.DataScope;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.github.xiaowuiot.vehicle.platform.common.PlatformError;
import io.github.xiaowuiot.vehicle.platform.common.Specs;
import io.github.xiaowuiot.vehicle.platform.org.OrganizationRepository;
import io.github.xiaowuiot.vehicle.platform.security.DataScopeResolver;
import io.github.xiaowuiot.vehicle.platform.security.SecurityContexts;
import io.github.xiaowuiot.vehicle.platform.vehicle.Vehicle;
import io.github.xiaowuiot.vehicle.platform.vehicle.VehicleRepository;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * 待审核注册（注册策略为 REVIEW 时）。通过后建终端档案（带车牌的一并建车辆），终端下次注册即可成功。
 * <p>
 * 待审核的终端还不属于任何组织，列表里又有终端号、车牌和来源地址，所以只有数据范围覆盖全部组织的用户
 * （超级管理员、管整个平台的管理员）能看和处理；只管一部分组织的用户在「终端」里直接登记自己的终端。
 */
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class RegistrationService {

    private final PendingRegistrationRepository pendings;
    private final TerminalRepository terminals;
    private final VehicleRepository vehicles;
    private final DataScopeResolver scopes;
    private final OrganizationRepository orgs;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public record ApproveRequest(@NotNull Long orgId, Boolean createVehicle) {
    }

    public record PendingView(long id, String terminalId, String protocolVersion, String makerId, String model,
                              String deviceNo, int plateColor, String plateNo, String remoteAddress, int attempts,
                              Instant lastAttemptAt, PendingRegistration.Status status, String handledBy,
                              Instant handledAt) {
    }

    @Transactional(readOnly = true)
    public PageResult<PendingView> page(String keyword, PendingRegistration.Status status, PageQuery page) {
        if (!coversAllOrgs()) {
            return new PageResult<>(List.of(), 0, page.page(), page.size());
        }
        var spec = Specs.<PendingRegistration>keyword(keyword, "terminalId", "plateNo")
                .and(Specs.eq("status", status));
        return PageQuery.result(pendings.findAll(spec, page.pageable(Sort.by(Sort.Direction.DESC, "lastAttemptAt"))),
                RegistrationService::view);
    }

    @Transactional
    public long approve(long id, ApproveRequest req) {
        PendingRegistration p = loadPending(id);
        scopes.checkOrg(req.orgId());
        if (terminals.existsByTerminalId(p.getTerminalId())) {
            throw new BizException(PlatformError.TERMINAL_EXISTS);
        }
        Terminal t = new Terminal();
        t.setTerminalId(p.getTerminalId());
        t.setProtocol(Protocol.JT808);
        t.setProtocolVersion(p.getProtocolVersion());
        t.setMakerId(p.getMakerId());
        t.setDeviceNo(p.getDeviceNo());
        t.setStatus(DeviceStatus.ACTIVE);
        t.setOrgId(req.orgId());
        t.setRemark(Messages.get("platform.device.approvedBy", SecurityContexts.operatorName()));
        var changed = DirectoryChanged.builder().terminal(p.getTerminalId());
        String plate = Vehicle.normalizePlate(p.getPlateNo());
        if (plate != null && !Boolean.FALSE.equals(req.createVehicle())) {
            boolean byVin = p.getPlateColor() == 0;
            Vehicle v = (byVin ? vehicles.findByVin(plate) : vehicles.findByPlateNoAndPlateColor(plate, p.getPlateColor()))
                    .orElseGet(() -> {
                        Vehicle n = new Vehicle();
                        n.setPlateNo(plate);
                        n.setPlateColor(byVin ? 9 : p.getPlateColor());
                        n.setVin(byVin ? plate : null);
                        n.setOrgId(req.orgId());
                        return vehicles.save(n);
                    });
            scopes.checkOrg(v.getOrgId());
            t.setVehicleId(v.getId());
            t.setPrimaryTerminal(terminals.findByVehicleId(v.getId()).isEmpty());
            changed.vehicle(v.getId()).plate(v.getPlateNo(), v.getPlateColor()).vin(v.getVin());
        }
        Terminal saved = terminals.save(t);
        handled(p, PendingRegistration.Status.APPROVED);
        events.publishEvent(changed.build());
        return saved.getId();
    }

    @Transactional
    public void reject(long id) {
        handled(loadPending(id), PendingRegistration.Status.REJECTED);
    }

    @Transactional
    public void delete(long id) {
        checkCoversAllOrgs();
        pendings.delete(pendings.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("platform.entity.registration"))));
    }

    private PendingRegistration loadPending(long id) {
        checkCoversAllOrgs();
        PendingRegistration p = pendings.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("platform.entity.registration")));
        if (p.getStatus() != PendingRegistration.Status.PENDING) {
            throw new BizException(PlatformError.REGISTRATION_HANDLED);
        }
        return p;
    }

    /** 当前用户的数据范围是否覆盖全部组织 */
    private boolean coversAllOrgs() {
        DataScope scope = scopes.current();
        return scope.unrestricted() || scope.orgIds().containsAll(orgs.findAllIds());
    }

    private void checkCoversAllOrgs() {
        if (!coversAllOrgs()) {
            throw new BizException(CommonError.FORBIDDEN, Messages.get("platform.device.reviewAllOrgsOnly"));
        }
    }

    private void handled(PendingRegistration p, PendingRegistration.Status status) {
        p.setStatus(status);
        p.setHandledBy(SecurityContexts.operatorName());
        p.setHandledAt(clock.instant());
    }

    private static PendingView view(PendingRegistration p) {
        return new PendingView(p.getId(), p.getTerminalId(), p.getProtocolVersion(), p.getMakerId(), p.getModel(),
                p.getDeviceNo(), p.getPlateColor(), p.getPlateNo(), p.getRemoteAddress(), p.getAttempts(),
                p.getLastAttemptAt(), p.getStatus(), p.getHandledBy(), p.getHandledAt());
    }
}

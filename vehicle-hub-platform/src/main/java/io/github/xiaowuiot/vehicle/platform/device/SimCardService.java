package io.github.xiaowuiot.vehicle.platform.device;

import io.github.xiaowuiot.vehicle.core.common.CommonError;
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
import io.github.xiaowuiot.vehicle.platform.org.OrgNames;
import io.github.xiaowuiot.vehicle.platform.org.OrganizationRepository;
import io.github.xiaowuiot.vehicle.platform.security.DataScopeResolver;
import io.github.xiaowuiot.vehicle.platform.tabular.ImportResult;
import io.github.xiaowuiot.vehicle.platform.tabular.ImportRow;
import io.github.xiaowuiot.vehicle.platform.tabular.TabularExport;
import jakarta.validation.Validator;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * SIM 卡台账。
 */
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class SimCardService {

    private final SimCardRepository sims;
    private final TerminalRepository terminals;
    private final OrganizationRepository orgs;
    private final DataScopeResolver scopes;
    private final TransactionTemplate tx;
    private final Validator validator;
    private final ZoneId zone;

    public record SimForm(@NotBlank @Size(max = 32) @Pattern(regexp = "[0-9A-Za-z]+") String iccid,
                          @Size(max = 20) @Pattern(regexp = "\\d*") String msisdn,
                          @Size(max = 16) String carrier,
                          @Size(max = 64) String planName,
                          SimCard.Status status,
                          Instant activatedAt,
                          Instant expiresAt,
                          @NotNull Long orgId,
                          @Size(max = 255) String remark) {
    }

    public record SimView(long id, String iccid, String msisdn, String carrier, String planName, SimCard.Status status,
                          Instant activatedAt, Instant expiresAt, long orgId, String remark, Instant createdAt) {
    }

    public record SimQuery(String keyword, Long orgId, SimCard.Status status) {
    }

    @Transactional(readOnly = true)
    public PageResult<SimView> page(SimQuery q, PageQuery page) {
        return PageQuery.result(sims.findAll(spec(q, scopes.current()), page.pageable()), SimCardService::view);
    }

    @Transactional
    public long create(SimForm form) {
        scopes.checkOrg(form.orgId());
        SimCard s = new SimCard();
        apply(s, form);
        return sims.save(s).getId();
    }

    @Transactional
    public void update(long id, SimForm form) {
        SimCard s = load(id);
        scopes.checkOrg(form.orgId());
        apply(s, form);
    }

    @Transactional
    public void delete(long id) {
        SimCard s = load(id);
        if (terminals.existsBySimCardId(id)) {
            throw BizException.i18n(PlatformError.IN_USE, "platform.sim.installed");
        }
        sims.delete(s);
    }

    public ImportResult.Outcome importRow(ImportRow row, OrgNames orgNames, long defaultOrgId) {
        SimForm form = Forms.validate(validator, new SimForm(row.require("ICCID"), row.get("platform.col.cardNo"), row.get("platform.col.carrier"),
                row.get("platform.col.plan"), Optional.ofNullable(row.get("platform.col.status")).map(SimCard.Status::valueOf).orElse(SimCard.Status.ACTIVE),
                date(row.get("platform.col.activationDate")), date(row.get("platform.col.expiryDate")),
                orgNames.resolve(row.get("platform.col.org"), defaultOrgId), row.get("platform.col.remark")));
        return tx.execute(st -> sims.findByIccid(form.iccid()).map(existing -> {
            update(existing.getId(), form);
            return ImportResult.Outcome.UPDATED;
        }).orElseGet(() -> {
            create(form);
            return ImportResult.Outcome.CREATED;
        }));
    }

    public TabularExport.Plan<SimCard> exportPlan(SimQuery q, DataScope scope, OrgNames orgNames) {
        Specification<SimCard> base = spec(q, scope);
        return new TabularExport.Plan<>(List.of(
                TabularExport.column("ICCID", SimCard::getIccid),
                TabularExport.column("platform.col.cardNo", SimCard::getMsisdn),
                TabularExport.column("platform.col.carrier", SimCard::getCarrier),
                TabularExport.column("platform.col.plan", SimCard::getPlanName),
                TabularExport.column("platform.col.status", SimCard::getStatus),
                TabularExport.column("platform.col.activationDate", s -> day(s.getActivatedAt())),
                TabularExport.column("platform.col.expiryDate", s -> day(s.getExpiresAt())),
                TabularExport.column("platform.col.org", s -> orgNames.name(s.getOrgId())),
                TabularExport.column("platform.col.remark", SimCard::getRemark)),
                TabularExport.keyset(cursor -> sims.findAll(base.and(Specs.idAfter(cursor)),
                        PageRequest.of(0, 1000, Sort.by("id"))).getContent(), SimCard::getId));
    }

    public OrgNames orgNames() {
        return OrgNames.load(orgs, scopes.current());
    }

    private Specification<SimCard> spec(SimQuery q, DataScope scope) {
        return scope.<SimCard>spec("orgId")
                .and(Specs.keyword(q.keyword(), "iccid", "msisdn"))
                .and(Specs.eq("orgId", q.orgId()))
                .and(Specs.eq("status", q.status()));
    }

    private SimCard load(long id) {
        SimCard s = sims.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("platform.entity.sim")));
        scopes.checkOrg(s.getOrgId());
        return s;
    }

    private void apply(SimCard s, SimForm form) {
        sims.findByIccid(form.iccid()).filter(o -> !Objects.equals(o.getId(), s.getId()))
                .ifPresent(o -> {
                    throw new BizException(PlatformError.SIM_EXISTS);
                });
        String msisdn = form.msisdn() == null || form.msisdn().isBlank() ? null : form.msisdn();
        if (msisdn != null) {
            sims.findByMsisdn(msisdn).filter(o -> !Objects.equals(o.getId(), s.getId()))
                    .ifPresent(o -> {
                        throw BizException.i18n(PlatformError.SIM_EXISTS, "platform.sim.msisdnExists", msisdn);
                    });
        }
        s.setIccid(form.iccid());
        s.setMsisdn(msisdn);
        s.setCarrier(form.carrier());
        s.setPlanName(form.planName());
        s.setStatus(form.status() == null ? SimCard.Status.ACTIVE : form.status());
        s.setActivatedAt(form.activatedAt());
        s.setExpiresAt(form.expiresAt());
        s.setOrgId(form.orgId());
        s.setRemark(form.remark());
    }

    private Instant date(String s) {
        if (s == null) {
            return null;
        }
        try {
            return LocalDate.parse(s.length() > 10 ? s.substring(0, 10) : s).atStartOfDay(zone).toInstant();
        } catch (RuntimeException e) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "platform.dateFormat", s);
        }
    }

    private String day(Instant t) {
        return t == null ? null : LocalDate.ofInstant(t, zone).toString();
    }

    private static SimView view(SimCard s) {
        return new SimView(s.getId(), s.getIccid(), s.getMsisdn(), s.getCarrier(), s.getPlanName(), s.getStatus(),
                s.getActivatedAt(), s.getExpiresAt(), s.getOrgId(), s.getRemark(), s.getCreatedAt());
    }
}

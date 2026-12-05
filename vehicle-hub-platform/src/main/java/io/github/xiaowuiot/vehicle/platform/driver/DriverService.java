package io.github.xiaowuiot.vehicle.platform.driver;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.common.DataScope;
import io.github.xiaowuiot.vehicle.platform.common.Forms;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.github.xiaowuiot.vehicle.platform.common.Specs;
import io.github.xiaowuiot.vehicle.platform.org.OrgHierarchy;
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
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 驾驶员档案。身份证号在列表里脱敏，详情接口才返回完整号码。
 */
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class DriverService {

    private final DriverRepository drivers;
    private final OrganizationRepository orgs;
    private final OrgHierarchy hierarchy;
    private final DataScopeResolver scopes;
    private final TransactionTemplate tx;
    private final Validator validator;

    public record DriverForm(@NotBlank @Size(max = 32) String name,
                             @Size(max = 32) String phone,
                             @Size(max = 32) String idCardNo,
                             @Size(max = 32) String licenseNo,
                             @Size(max = 8) String licenseClass,
                             @Pattern(regexp = "(\\d{4}-\\d{2}-\\d{2})?", message = "{platform.validation.dateFormat}") String licenseExpiry,
                             @Size(max = 32) String certificateNo,
                             @NotNull Long orgId,
                             @Size(max = 255) String remark) {
    }

    public record DriverView(long id, String name, String phone, String idCardNo, String licenseNo,
                             String licenseClass, String licenseExpiry, String certificateNo, long orgId, String remark,
                             Instant createdAt) {
    }

    public record DriverQuery(String keyword, Long orgId) {
    }

    @Transactional(readOnly = true)
    public PageResult<DriverView> page(DriverQuery q, PageQuery page) {
        return PageQuery.result(drivers.findAll(spec(q, scopes.current()), page.pageable()), d -> view(d, true));
    }

    @Transactional(readOnly = true)
    public DriverView get(long id) {
        return view(load(id), false);
    }

    @Transactional
    public long create(DriverForm form) {
        scopes.checkOrg(form.orgId());
        Driver d = new Driver();
        apply(d, form);
        return drivers.save(d).getId();
    }

    @Transactional
    public void update(long id, DriverForm form) {
        Driver d = load(id);
        scopes.checkOrg(form.orgId());
        apply(d, form);
    }

    @Transactional
    public void delete(long id) {
        drivers.delete(load(id));
    }

    public ImportResult.Outcome importRow(ImportRow row, OrgNames orgNames, long defaultOrgId) {
        DriverForm form = Forms.validate(validator, new DriverForm(row.require("platform.col.name"), row.get("platform.col.phone"), row.get("platform.col.idCardNo"),
                row.get("platform.col.licenseNo"), row.get("platform.col.licenseClass"), row.get("platform.col.licenseExpiry"), row.get("platform.col.certificateNo"),
                orgNames.resolve(row.get("platform.col.org"), defaultOrgId), row.get("platform.col.remark")));
        return tx.execute(s -> {
            var existing = form.certificateNo() == null ? Optional.<Driver>empty()
                    : drivers.findByCertificateNo(form.certificateNo());
            if (existing.isPresent()) {
                update(existing.get().getId(), form);
                return ImportResult.Outcome.UPDATED;
            }
            create(form);
            return ImportResult.Outcome.CREATED;
        });
    }

    public TabularExport.Plan<Driver> exportPlan(DriverQuery q, DataScope scope, OrgNames orgNames) {
        Specification<Driver> base = spec(q, scope);
        return new TabularExport.Plan<>(List.of(
                TabularExport.column("platform.col.name", Driver::getName),
                TabularExport.column("platform.col.phone", Driver::getPhone),
                TabularExport.column("platform.col.idCardNo", d -> mask(d.getIdCardNo())),
                TabularExport.column("platform.col.licenseNo", Driver::getLicenseNo),
                TabularExport.column("platform.col.licenseClass", Driver::getLicenseClass),
                TabularExport.column("platform.col.licenseExpiry", Driver::getLicenseExpiry),
                TabularExport.column("platform.col.certificateNo", Driver::getCertificateNo),
                TabularExport.column("platform.col.org", d -> orgNames.name(d.getOrgId())),
                TabularExport.column("platform.col.remark", Driver::getRemark)),
                TabularExport.keyset(cursor -> drivers.findAll(base.and(Specs.idAfter(cursor)),
                        PageRequest.of(0, 1000, Sort.by("id"))).getContent(), Driver::getId));
    }

    public OrgNames orgNames() {
        return OrgNames.load(orgs, scopes.current());
    }

    private Specification<Driver> spec(DriverQuery q, DataScope scope) {
        Specification<Driver> spec = scope.<Driver>spec("orgId")
                .and(Specs.keyword(q.keyword(), "name", "phone", "certificateNo", "licenseNo"));
        if (q.orgId() != null) {
            spec = spec.and(Specs.in("orgId", hierarchy.subtree(q.orgId())));
        }
        return spec;
    }

    private Driver load(long id) {
        Driver d = drivers.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("platform.entity.driver")));
        scopes.checkOrg(d.getOrgId());
        return d;
    }

    private void apply(Driver d, DriverForm form) {
        String cert = form.certificateNo() == null || form.certificateNo().isBlank() ? null : form.certificateNo().trim();
        if (cert != null) {
            drivers.findByCertificateNo(cert).filter(o -> !Objects.equals(o.getId(), d.getId()))
                    .ifPresent(o -> {
                        throw BizException.i18n(CommonError.CONFLICT,
                                "platform.driver.certExists", cert);
                    });
        }
        d.setName(form.name().trim());
        d.setPhone(form.phone());
        // 导出的身份证号是脱敏的，原样导回来时不覆盖
        if (form.idCardNo() == null || !form.idCardNo().contains("*")) {
            d.setIdCardNo(form.idCardNo());
        }
        d.setLicenseNo(form.licenseNo());
        d.setLicenseClass(form.licenseClass());
        d.setLicenseExpiry(form.licenseExpiry() == null || form.licenseExpiry().isBlank() ? null : form.licenseExpiry());
        d.setCertificateNo(cert);
        d.setOrgId(form.orgId());
        d.setRemark(form.remark());
    }

    /** 身份证号只留前 3 后 4。 */
    static String mask(String idCard) {
        if (idCard == null || idCard.length() < 8) {
            return idCard;
        }
        return idCard.substring(0, 3) + "*".repeat(idCard.length() - 7) + idCard.substring(idCard.length() - 4);
    }

    private static DriverView view(Driver d, boolean masked) {
        return new DriverView(d.getId(), d.getName(), d.getPhone(), masked ? mask(d.getIdCardNo()) : d.getIdCardNo(),
                d.getLicenseNo(), d.getLicenseClass(), d.getLicenseExpiry(), d.getCertificateNo(), d.getOrgId(),
                d.getRemark(), d.getCreatedAt());
    }
}

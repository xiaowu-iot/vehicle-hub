package io.github.xiaowuiot.vehicle.platform.device;

import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.audit.Audited;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.github.xiaowuiot.vehicle.platform.org.OrgNames;
import io.github.xiaowuiot.vehicle.platform.security.DataScopeResolver;
import io.github.xiaowuiot.vehicle.platform.security.SecurityContexts;
import io.github.xiaowuiot.vehicle.platform.tabular.ImportResult;
import io.github.xiaowuiot.vehicle.platform.tabular.TabularExport;
import io.github.xiaowuiot.vehicle.platform.tabular.TabularFormat;
import io.github.xiaowuiot.vehicle.platform.tabular.TabularImport;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.time.ZoneId;
import java.util.List;

/**
 * 终端型号、SIM 卡、待审核注册。
 */
@Tag(name = "终端型号 / SIM 卡 / 注册审核")
@RestController
@RequestMapping("/api/v1")
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class DeviceCatalogController {

    private final TerminalModelService models;
    private final SimCardService sims;
    private final RegistrationService registrations;
    private final DataScopeResolver scopes;
    private final ZoneId zone;

    // ---------------- 终端型号 ----------------

    @Operation(summary = "终端型号列表")
    @PreAuthorize("hasAuthority('device:view')")
    @GetMapping("/terminal-models")
    public ApiResponse<List<TerminalModelService.ModelView>> models() {
        return ApiResponse.ok(models.list());
    }

    @Operation(summary = "新增终端型号")
    @PreAuthorize("hasAuthority('device:manage')")
    @Audited(module = "device", action = "新增终端型号", target = "#form.maker() + ' ' + #form.model()")
    @PostMapping("/terminal-models")
    public ApiResponse<Long> createModel(@Valid @RequestBody TerminalModelService.ModelForm form) {
        return ApiResponse.ok(models.create(form));
    }

    @Operation(summary = "修改终端型号")
    @PreAuthorize("hasAuthority('device:manage')")
    @Audited(module = "device", action = "修改终端型号", target = "#id")
    @PutMapping("/terminal-models/{id}")
    public ApiResponse<Void> updateModel(@PathVariable long id, @Valid @RequestBody TerminalModelService.ModelForm form) {
        models.update(id, form);
        return ApiResponse.ok();
    }

    @Operation(summary = "删除终端型号")
    @PreAuthorize("hasAuthority('device:manage')")
    @Audited(module = "device", action = "删除终端型号", target = "#id")
    @DeleteMapping("/terminal-models/{id}")
    public ApiResponse<Void> deleteModel(@PathVariable long id) {
        models.delete(id);
        return ApiResponse.ok();
    }

    // ---------------- SIM 卡 ----------------

    @Operation(summary = "SIM 卡列表", description = "关键字匹配 ICCID、卡号")
    @PreAuthorize("hasAuthority('device:view')")
    @GetMapping("/sim-cards")
    public ApiResponse<PageResult<SimCardService.SimView>> simCards(SimCardService.SimQuery query, PageQuery page) {
        return ApiResponse.ok(sims.page(query, page));
    }

    @Operation(summary = "新增 SIM 卡")
    @PreAuthorize("hasAuthority('device:manage')")
    @Audited(module = "device", action = "新增 SIM 卡", target = "#form.iccid()")
    @PostMapping("/sim-cards")
    public ApiResponse<Long> createSim(@Valid @RequestBody SimCardService.SimForm form) {
        return ApiResponse.ok(sims.create(form));
    }

    @Operation(summary = "修改 SIM 卡")
    @PreAuthorize("hasAuthority('device:manage')")
    @Audited(module = "device", action = "修改 SIM 卡", target = "#form.iccid()")
    @PutMapping("/sim-cards/{id}")
    public ApiResponse<Void> updateSim(@PathVariable long id, @Valid @RequestBody SimCardService.SimForm form) {
        sims.update(id, form);
        return ApiResponse.ok();
    }

    @Operation(summary = "删除 SIM 卡")
    @PreAuthorize("hasAuthority('device:manage')")
    @Audited(module = "device", action = "删除 SIM 卡", target = "#id")
    @DeleteMapping("/sim-cards/{id}")
    public ApiResponse<Void> deleteSim(@PathVariable long id) {
        sims.delete(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "导入 SIM 卡", description = "表头：ICCID、卡号、运营商、套餐、状态、激活日期、到期日期、所属组织、备注。按 ICCID 更新或新建")
    @PreAuthorize("hasAuthority('device:manage')")
    @Audited(module = "device", action = "导入 SIM 卡", target = "#file.originalFilename")
    @PostMapping(path = "/sim-cards/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<ImportResult> importSims(@RequestPart("file") MultipartFile file,
                                                @RequestParam(required = false) Long orgId) {
        long defaultOrg = orgId != null ? orgId : SecurityContexts.requirePrincipal().orgId();
        scopes.checkOrg(defaultOrg);
        OrgNames names = sims.orgNames();
        return ApiResponse.ok(TabularImport.run(file, row -> sims.importRow(row, names, defaultOrg)));
    }

    @Operation(summary = "导出 SIM 卡")
    @PreAuthorize("hasAuthority('device:view')")
    @GetMapping("/sim-cards/export")
    public ResponseEntity<StreamingResponseBody> exportSims(SimCardService.SimQuery query,
                                                            @RequestParam(required = false) String format) {
        var plan = sims.exportPlan(query, scopes.current(), sims.orgNames());
        return TabularExport.response("sim-cards", TabularFormat.of(format), zone, plan.columns(), plan.source());
    }

    // ---------------- 待审核注册 ----------------

    @Operation(summary = "注册申请列表", description = "注册策略为 REVIEW 时未登记终端的注册请求")
    @PreAuthorize("hasAuthority('device:manage')")
    @GetMapping("/registrations")
    public ApiResponse<PageResult<RegistrationService.PendingView>> registrations(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) PendingRegistration.Status status, PageQuery page) {
        return ApiResponse.ok(registrations.page(keyword, status, page));
    }

    @Operation(summary = "通过注册申请", description = "建终端档案（带车牌的一并建车辆），终端下次注册即可成功")
    @PreAuthorize("hasAuthority('device:manage')")
    @Audited(module = "device", action = "通过注册申请", target = "#id")
    @PostMapping("/registrations/{id}/approve")
    public ApiResponse<Long> approve(@PathVariable long id, @Valid @RequestBody RegistrationService.ApproveRequest req) {
        return ApiResponse.ok(registrations.approve(id, req));
    }

    @Operation(summary = "拒绝注册申请")
    @PreAuthorize("hasAuthority('device:manage')")
    @Audited(module = "device", action = "拒绝注册申请", target = "#id")
    @PostMapping("/registrations/{id}/reject")
    public ApiResponse<Void> reject(@PathVariable long id) {
        registrations.reject(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "删除注册申请")
    @PreAuthorize("hasAuthority('device:manage')")
    @DeleteMapping("/registrations/{id}")
    public ApiResponse<Void> deleteRegistration(@PathVariable long id) {
        registrations.delete(id);
        return ApiResponse.ok();
    }
}

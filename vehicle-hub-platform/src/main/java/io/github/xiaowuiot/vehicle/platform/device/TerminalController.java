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

@Tag(name = "终端")
@RestController
@RequestMapping("/api/v1/terminals")
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class TerminalController {

    private final TerminalService service;
    private final DataScopeResolver scopes;
    private final ZoneId zone;

    @Operation(summary = "终端列表", description = "关键字匹配终端号、IMEI、终端 ID；按组织过滤时包含下级")
    @PreAuthorize("hasAuthority('device:view')")
    @GetMapping
    public ApiResponse<PageResult<TerminalService.TerminalView>> page(TerminalService.TerminalQuery query, PageQuery page) {
        return ApiResponse.ok(service.page(query, page));
    }

    @Operation(summary = "终端详情")
    @PreAuthorize("hasAuthority('device:view')")
    @GetMapping("/{id}")
    public ApiResponse<TerminalService.TerminalView> get(@PathVariable long id) {
        return ApiResponse.ok(service.get(id));
    }

    @Operation(summary = "登记终端")
    @PreAuthorize("hasAuthority('device:manage')")
    @Audited(module = "device", action = "登记终端", target = "#form.terminalId()")
    @PostMapping
    public ApiResponse<Long> create(@Valid @RequestBody TerminalService.TerminalForm form) {
        return ApiResponse.ok(service.create(form));
    }

    @Operation(summary = "修改终端", description = "停用后在线连接会被断开")
    @PreAuthorize("hasAuthority('device:manage')")
    @Audited(module = "device", action = "修改终端", target = "#form.terminalId()")
    @PutMapping("/{id}")
    public ApiResponse<Void> update(@PathVariable long id, @Valid @RequestBody TerminalService.TerminalForm form) {
        service.update(id, form);
        return ApiResponse.ok();
    }

    @Operation(summary = "删除终端")
    @PreAuthorize("hasAuthority('device:manage')")
    @Audited(module = "device", action = "删除终端", target = "#id")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable long id) {
        service.delete(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "绑定车辆", description = "车辆没有主终端时自动设为主终端；primary=true 强制设为主终端")
    @PreAuthorize("hasAuthority('device:manage') and hasAuthority('vehicle:manage')")
    @Audited(module = "device", action = "终端绑定车辆", target = "#id + ' -> ' + #req.vehicleId()")
    @PostMapping("/{id}/bind")
    public ApiResponse<Void> bind(@PathVariable long id, @Valid @RequestBody TerminalService.BindRequest req) {
        service.bind(id, req);
        return ApiResponse.ok();
    }

    @Operation(summary = "解绑车辆")
    @PreAuthorize("hasAuthority('device:manage') and hasAuthority('vehicle:manage')")
    @Audited(module = "device", action = "终端解绑车辆", target = "#id")
    @PostMapping("/{id}/unbind")
    public ApiResponse<Void> unbind(@PathVariable long id) {
        service.unbind(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "重置鉴权码", description = "终端会被断开并需要重新注册")
    @PreAuthorize("hasAuthority('device:manage')")
    @Audited(module = "device", action = "重置鉴权码", target = "#id")
    @PostMapping("/{id}/reset-auth")
    public ApiResponse<Void> resetAuth(@PathVariable long id) {
        service.resetAuth(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "导入终端", description = "表头：终端号、协议、协议版本、终端ID、IMEI、固件版本、厂商、型号、SIM卡号、所属组织、绑定车牌、状态、备注。按终端号更新或新建")
    @PreAuthorize("hasAuthority('device:manage')")
    @Audited(module = "device", action = "导入终端", target = "#file.originalFilename")
    @PostMapping(path = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<ImportResult> importFile(@RequestPart("file") MultipartFile file,
                                                @RequestParam(required = false) Long orgId) {
        long defaultOrg = orgId != null ? orgId : SecurityContexts.requirePrincipal().orgId();
        scopes.checkOrg(defaultOrg);
        OrgNames names = service.orgNames();
        return ApiResponse.ok(TabularImport.run(file, row -> service.importRow(row, names, defaultOrg)));
    }

    @Operation(summary = "导出终端", description = "条件同列表，format=xlsx（默认）或 csv")
    @PreAuthorize("hasAuthority('device:view')")
    @GetMapping("/export")
    public ResponseEntity<StreamingResponseBody> export(TerminalService.TerminalQuery query,
                                                        @RequestParam(required = false) String format) {
        var plan = service.exportPlan(query, scopes.current(), service.orgNames());
        return TabularExport.response("terminals", TabularFormat.of(format), zone, plan.columns(), plan.source());
    }
}

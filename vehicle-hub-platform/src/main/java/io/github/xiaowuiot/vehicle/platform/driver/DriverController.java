package io.github.xiaowuiot.vehicle.platform.driver;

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

@Tag(name = "驾驶员")
@RestController
@RequestMapping("/api/v1/drivers")
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class DriverController {

    private final DriverService service;
    private final DataScopeResolver scopes;
    private final ZoneId zone;

    @Operation(summary = "驾驶员列表", description = "关键字匹配姓名、手机号、从业资格证号、驾驶证号；身份证号脱敏")
    @PreAuthorize("hasAuthority('vehicle:view')")
    @GetMapping
    public ApiResponse<PageResult<DriverService.DriverView>> page(DriverService.DriverQuery query, PageQuery page) {
        return ApiResponse.ok(service.page(query, page));
    }

    @Operation(summary = "驾驶员详情", description = "含完整身份证号，需要管理权限")
    @PreAuthorize("hasAuthority('vehicle:manage')")
    @GetMapping("/{id}")
    public ApiResponse<DriverService.DriverView> get(@PathVariable long id) {
        return ApiResponse.ok(service.get(id));
    }

    @Operation(summary = "新增驾驶员")
    @PreAuthorize("hasAuthority('vehicle:manage')")
    @Audited(module = "driver", action = "新增驾驶员", target = "#form.name()")
    @PostMapping
    public ApiResponse<Long> create(@Valid @RequestBody DriverService.DriverForm form) {
        return ApiResponse.ok(service.create(form));
    }

    @Operation(summary = "修改驾驶员")
    @PreAuthorize("hasAuthority('vehicle:manage')")
    @Audited(module = "driver", action = "修改驾驶员", target = "#form.name()")
    @PutMapping("/{id}")
    public ApiResponse<Void> update(@PathVariable long id, @Valid @RequestBody DriverService.DriverForm form) {
        service.update(id, form);
        return ApiResponse.ok();
    }

    @Operation(summary = "删除驾驶员")
    @PreAuthorize("hasAuthority('vehicle:manage')")
    @Audited(module = "driver", action = "删除驾驶员", target = "#id")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable long id) {
        service.delete(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "导入驾驶员", description = "表头：姓名、手机号、身份证号、驾驶证号、准驾车型、驾驶证有效期、从业资格证号、所属组织、备注。按从业资格证号更新或新建")
    @PreAuthorize("hasAuthority('vehicle:manage')")
    @Audited(module = "driver", action = "导入驾驶员", target = "#file.originalFilename")
    @PostMapping(path = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<ImportResult> importFile(@RequestPart("file") MultipartFile file,
                                                @RequestParam(required = false) Long orgId) {
        long defaultOrg = orgId != null ? orgId : SecurityContexts.requirePrincipal().orgId();
        scopes.checkOrg(defaultOrg);
        OrgNames names = service.orgNames();
        return ApiResponse.ok(TabularImport.run(file, row -> service.importRow(row, names, defaultOrg)));
    }

    @Operation(summary = "导出驾驶员", description = "身份证号脱敏")
    @PreAuthorize("hasAuthority('vehicle:view')")
    @GetMapping("/export")
    public ResponseEntity<StreamingResponseBody> export(DriverService.DriverQuery query,
                                                        @RequestParam(required = false) String format) {
        var plan = service.exportPlan(query, scopes.current(), service.orgNames());
        return TabularExport.response("drivers", TabularFormat.of(format), zone, plan.columns(), plan.source());
    }
}

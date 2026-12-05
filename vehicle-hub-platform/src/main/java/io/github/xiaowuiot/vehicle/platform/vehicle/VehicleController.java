package io.github.xiaowuiot.vehicle.platform.vehicle;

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

@Tag(name = "车辆")
@RestController
@RequestMapping("/api/v1/vehicles")
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class VehicleController {

    private final VehicleService service;
    private final DataScopeResolver scopes;
    private final ZoneId zone;

    @Operation(summary = "车辆列表", description = "关键字匹配车牌、VIN；按组织过滤时包含下级组织")
    @PreAuthorize("hasAuthority('vehicle:view')")
    @GetMapping
    public ApiResponse<PageResult<VehicleService.VehicleView>> page(VehicleService.VehicleQuery query, PageQuery page) {
        return ApiResponse.ok(service.page(query, page));
    }

    @Operation(summary = "车辆详情")
    @PreAuthorize("hasAuthority('vehicle:view')")
    @GetMapping("/{id}")
    public ApiResponse<VehicleService.VehicleView> get(@PathVariable long id) {
        return ApiResponse.ok(service.get(id));
    }

    @Operation(summary = "新增车辆")
    @PreAuthorize("hasAuthority('vehicle:manage')")
    @Audited(module = "vehicle", action = "新增车辆", target = "#form.plateNo()")
    @PostMapping
    public ApiResponse<Long> create(@Valid @RequestBody VehicleService.VehicleForm form) {
        return ApiResponse.ok(service.create(form));
    }

    @Operation(summary = "修改车辆")
    @PreAuthorize("hasAuthority('vehicle:manage')")
    @Audited(module = "vehicle", action = "修改车辆", target = "#form.plateNo()")
    @PutMapping("/{id}")
    public ApiResponse<Void> update(@PathVariable long id, @Valid @RequestBody VehicleService.VehicleForm form) {
        service.update(id, form);
        return ApiResponse.ok();
    }

    @Operation(summary = "删除车辆", description = "绑定的终端自动解绑")
    @PreAuthorize("hasAuthority('vehicle:manage')")
    @Audited(module = "vehicle", action = "删除车辆", target = "#id")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable long id) {
        service.delete(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "导入车辆", description = "xlsx 或 csv，表头：车牌号、车牌颜色、VIN、车型、所属组织、备注。按车牌 + 颜色更新或新建；所属组织为空时放到 orgId（默认当前用户的组织）")
    @PreAuthorize("hasAuthority('vehicle:manage')")
    @Audited(module = "vehicle", action = "导入车辆", target = "#file.originalFilename")
    @PostMapping(path = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<ImportResult> importFile(@RequestPart("file") MultipartFile file,
                                                @RequestParam(required = false) Long orgId) {
        long defaultOrg = orgId != null ? orgId : SecurityContexts.requirePrincipal().orgId();
        scopes.checkOrg(defaultOrg);
        OrgNames names = service.orgNames();
        return ApiResponse.ok(TabularImport.run(file, row -> service.importRow(row, names, defaultOrg)));
    }

    @Operation(summary = "导出车辆", description = "条件同列表；format=xlsx（默认）或 csv，流式输出")
    @PreAuthorize("hasAuthority('vehicle:view')")
    @GetMapping("/export")
    public ResponseEntity<StreamingResponseBody> export(VehicleService.VehicleQuery query,
                                                        @RequestParam(required = false) String format) {
        OrgNames names = service.orgNames();
        return TabularExport.response("vehicles", TabularFormat.of(format), zone, service.exportColumns(names),
                service.exportSource(query, scopes.current()));
    }
}

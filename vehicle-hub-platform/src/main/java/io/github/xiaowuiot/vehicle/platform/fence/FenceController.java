package io.github.xiaowuiot.vehicle.platform.fence;

import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.geo.CoordinateSystem;
import io.github.xiaowuiot.vehicle.platform.audit.Audited;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "电子围栏")
@RestController
@RequestMapping("/api/v1/fences")
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class FenceController {

    private final FenceService service;

    public record VehiclesRequest(@NotEmpty @Size(max = 500) List<Long> vehicleIds) {
    }

    public record EnabledRequest(boolean enabled) {
    }

    @Operation(summary = "围栏列表", description = "coord 指定返回顶点的坐标系，默认 WGS84")
    @PreAuthorize("hasAuthority('fence:manage')")
    @GetMapping
    public ApiResponse<PageResult<FenceService.FenceView>> page(FenceService.FenceQuery query, PageQuery page) {
        return ApiResponse.ok(service.page(query, page));
    }

    @Operation(summary = "围栏详情")
    @PreAuthorize("hasAuthority('fence:manage')")
    @GetMapping("/{id}")
    public ApiResponse<FenceService.FenceView> get(@PathVariable long id,
                                                   @RequestParam(required = false) CoordinateSystem coord) {
        return ApiResponse.ok(service.get(id, coord));
    }

    @Operation(summary = "新增围栏", description = """
            shape：CIRCLE（points 为中心点 1 个 + radius 米）、RECTANGLE（左上、右下 2 个角点）、POLYGON（≥3 个顶点）、
            ROUTE（≥2 个拐点 + width 米）。points 的坐标系用 coord 指明（默认 WGS84），服务端统一转成 WGS84 存储。""")
    @PreAuthorize("hasAuthority('fence:manage')")
    @Audited(module = "fence", action = "新增围栏", target = "#form.name()")
    @PostMapping
    public ApiResponse<Long> create(@Valid @RequestBody FenceService.FenceForm form) {
        return ApiResponse.ok(service.create(form));
    }

    @Operation(summary = "修改围栏")
    @PreAuthorize("hasAuthority('fence:manage')")
    @Audited(module = "fence", action = "修改围栏", target = "#form.name()")
    @PutMapping("/{id}")
    public ApiResponse<Void> update(@PathVariable long id, @Valid @RequestBody FenceService.FenceForm form) {
        service.update(id, form);
        return ApiResponse.ok();
    }

    @Operation(summary = "启用 / 停用围栏")
    @PreAuthorize("hasAuthority('fence:manage')")
    @Audited(module = "fence", action = "启停围栏", target = "#id + ' ' + #req.enabled()")
    @PutMapping("/{id}/enabled")
    public ApiResponse<Void> setEnabled(@PathVariable long id, @RequestBody EnabledRequest req) {
        service.setEnabled(id, req.enabled());
        return ApiResponse.ok();
    }

    @Operation(summary = "删除围栏", description = "被报警规则引用时不能删除")
    @PreAuthorize("hasAuthority('fence:manage')")
    @Audited(module = "fence", action = "删除围栏", target = "#id")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable long id) {
        service.delete(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "下发到终端", description = "给车辆的主终端异步下发 0x8600~0x8606，返回每辆车的指令记录 ID，结果在指令记录里查")
    @PreAuthorize("hasAuthority('fence:manage') and hasAuthority('command:send')")
    @Audited(module = "fence", action = "围栏下发终端", target = "#id")
    @PostMapping("/{id}/download")
    public ApiResponse<List<FenceService.DownloadResult>> download(@PathVariable long id,
                                                                   @Valid @RequestBody VehiclesRequest req) {
        return ApiResponse.ok(service.download(id, req.vehicleIds()));
    }

    @Operation(summary = "从终端删除", description = "异步下发 0x8601~0x8607 删除这个区域")
    @PreAuthorize("hasAuthority('fence:manage') and hasAuthority('command:send')")
    @Audited(module = "fence", action = "从终端删除围栏", target = "#id")
    @PostMapping("/{id}/remove-from-terminals")
    public ApiResponse<List<FenceService.DownloadResult>> remove(@PathVariable long id,
                                                                 @Valid @RequestBody VehiclesRequest req) {
        return ApiResponse.ok(service.removeFromTerminals(id, req.vehicleIds()));
    }
}

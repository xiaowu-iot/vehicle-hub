package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.audit.Audited;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "报警规则")
@RestController
@RequestMapping("/api/v1/alarm-rules")
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class RuleController {

    private final RuleService service;

    public record EnabledRequest(boolean enabled) {
    }

    @Operation(summary = "规则类型", description = "每种规则的参数说明和会产生的报警类型")
    @PreAuthorize("hasAuthority('rule:manage')")
    @GetMapping("/types")
    public ApiResponse<List<RuleService.RuleTypeView>> types() {
        return ApiResponse.ok(RuleService.types());
    }

    @Operation(summary = "规则列表")
    @PreAuthorize("hasAuthority('rule:manage')")
    @GetMapping
    public ApiResponse<PageResult<RuleService.RuleView>> page(RuleService.RuleQuery query, PageQuery page) {
        return ApiResponse.ok(service.page(query, page));
    }

    @Operation(summary = "规则详情")
    @PreAuthorize("hasAuthority('rule:manage')")
    @GetMapping("/{id}")
    public ApiResponse<RuleService.RuleView> get(@PathVariable long id) {
        return ApiResponse.ok(service.get(id));
    }

    @Operation(summary = "新增规则", description = """
            例：{"name":"高速限速","params":{"type":"OVERSPEED","speedLimit":100,"durationSeconds":10},
            "orgIds":[1],"schedule":{"slots":[{"days":[1,2,3,4,5],"from":"07:00","to":"19:00"}]},"level":3}
            保存后立即生效（热更新），不用重启。""")
    @PreAuthorize("hasAuthority('rule:manage')")
    @Audited(module = "alarm", action = "新增报警规则", target = "#form.name()")
    @PostMapping
    public ApiResponse<Long> create(@Valid @RequestBody RuleService.RuleForm form) {
        return ApiResponse.ok(service.create(form));
    }

    @Operation(summary = "修改规则")
    @PreAuthorize("hasAuthority('rule:manage')")
    @Audited(module = "alarm", action = "修改报警规则", target = "#form.name()")
    @PutMapping("/{id}")
    public ApiResponse<Void> update(@PathVariable long id, @Valid @RequestBody RuleService.RuleForm form) {
        service.update(id, form);
        return ApiResponse.ok();
    }

    @Operation(summary = "启用 / 停用规则")
    @PreAuthorize("hasAuthority('rule:manage')")
    @Audited(module = "alarm", action = "启停报警规则", target = "#id + ' ' + #req.enabled()")
    @PutMapping("/{id}/enabled")
    public ApiResponse<Void> setEnabled(@PathVariable long id, @RequestBody EnabledRequest req) {
        service.setEnabled(id, req.enabled());
        return ApiResponse.ok();
    }

    @Operation(summary = "删除规则", description = "这条规则产生的未结束报警会在下一个定位点自动结束")
    @PreAuthorize("hasAuthority('rule:manage')")
    @Audited(module = "alarm", action = "删除报警规则", target = "#id")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable long id) {
        service.delete(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "车辆限速列表", description = "超速规则勾选 useVehicleLimit 时，这些车辆按自己的限速判断")
    @PreAuthorize("hasAuthority('rule:manage')")
    @GetMapping("/speed-limits")
    public ApiResponse<List<RuleService.SpeedLimitView>> speedLimits() {
        return ApiResponse.ok(service.speedLimits());
    }

    @Operation(summary = "设置车辆限速", description = "speedLimit 为空或 0 表示取消")
    @PreAuthorize("hasAuthority('rule:manage')")
    @Audited(module = "alarm", action = "设置车辆限速", target = "#vehicleId + ' ' + #form.speedLimit()")
    @PutMapping("/speed-limits/{vehicleId}")
    public ApiResponse<Void> setSpeedLimit(@PathVariable long vehicleId,
                                           @Valid @RequestBody RuleService.SpeedLimitForm form) {
        service.setSpeedLimit(vehicleId, form.speedLimit());
        return ApiResponse.ok();
    }
}

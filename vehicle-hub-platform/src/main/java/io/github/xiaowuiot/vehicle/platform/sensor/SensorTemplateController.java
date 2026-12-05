package io.github.xiaowuiot.vehicle.platform.sensor;

import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.audit.Audited;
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
import java.util.Map;

@Tag(name = "传感器模板")
@RestController
@RequestMapping("/api/v1/sensor-templates")
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class SensorTemplateController {

    private final SensorTemplateService service;

    public record PreviewRequest(@Valid List<SensorField> fields, SensorField.Source source, int selector, String hex) {
    }

    @Operation(summary = "模板列表")
    @PreAuthorize("hasAuthority('device:view')")
    @GetMapping
    public ApiResponse<List<SensorTemplateService.TemplateView>> list() {
        return ApiResponse.ok(service.list());
    }

    @Operation(summary = "新增模板", description = "字段定义：从 0x0900 某个透传类型或 0x0200 某个附加信息 ID 的第几个字节取多长、什么类型、倍率和单位")
    @PreAuthorize("hasAuthority('device:manage')")
    @Audited(module = "sensor", action = "新增传感器模板", target = "#form.name()")
    @PostMapping
    public ApiResponse<Long> create(@Valid @RequestBody SensorTemplateService.TemplateForm form) {
        return ApiResponse.ok(service.create(form));
    }

    @Operation(summary = "修改模板")
    @PreAuthorize("hasAuthority('device:manage')")
    @Audited(module = "sensor", action = "修改传感器模板", target = "#form.name()")
    @PutMapping("/{id}")
    public ApiResponse<Void> update(@PathVariable long id, @Valid @RequestBody SensorTemplateService.TemplateForm form) {
        service.update(id, form);
        return ApiResponse.ok();
    }

    @Operation(summary = "删除模板")
    @PreAuthorize("hasAuthority('device:manage')")
    @Audited(module = "sensor", action = "删除传感器模板", target = "#id")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable long id) {
        service.delete(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "试解析", description = "用一段十六进制样例数据试一下模板，编辑模板时实时预览")
    @PreAuthorize("hasAuthority('device:view')")
    @PostMapping("/preview")
    public ApiResponse<Map<String, Object>> preview(@Valid @RequestBody PreviewRequest req) {
        byte[] data = SensorParser.fromHex(req.hex());
        if (data == null) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "platform.sensor.badHex");
        }
        return ApiResponse.ok(SensorParser.parse(req.fields(), req.source(), req.selector(), data));
    }
}

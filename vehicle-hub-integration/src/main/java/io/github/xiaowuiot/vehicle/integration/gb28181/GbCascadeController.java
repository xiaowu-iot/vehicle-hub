package io.github.xiaowuiot.vehicle.integration.gb28181;

import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.integration.IntegrationError;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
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

/**
 * GB/T 28181 级联：本平台作为下级平台注册到上级国标平台，车辆的 1078 视频通道作为国标通道报上去。
 */
@Tag(name = "国标级联", description = "作为下级平台向上级国标平台注册、报目录、推视频")
@RestController
@RequestMapping("/api/v1/gb-cascade")
@ConditionalOnHubRole(HubRole.INTEGRATION)
@RequiredArgsConstructor
public class GbCascadeController {

    private static final String VIEW = "hasAuthority('gbcascade:view')";
    private static final String MANAGE = "hasAuthority('gbcascade:manage')";

    private final GbCascadeAdminService admin;
    private final ObjectProvider<GbCascadeService> service;

    @Operation(summary = "级联服务状态", description = "本地 SIP 地址、端口；没有启用的上级时服务不启动")
    @PreAuthorize(VIEW)
    @GetMapping("/status")
    public ApiResponse<GbCascadeService.ServiceStatus> status() {
        GbCascadeService s = service.getIfAvailable();
        return ApiResponse.ok(s == null ? new GbCascadeService.ServiceStatus(false, null, 0, null) : s.status());
    }

    @Operation(summary = "上级平台列表（含注册状态）")
    @PreAuthorize(VIEW)
    @GetMapping("/upstreams")
    public ApiResponse<List<GbCascadeAdminService.UpstreamView>> list() {
        return ApiResponse.ok(admin.list());
    }

    @Operation(summary = "上级平台详情")
    @PreAuthorize(VIEW)
    @GetMapping("/upstreams/{id}")
    public ApiResponse<GbCascadeAdminService.UpstreamView> get(@PathVariable long id) {
        return ApiResponse.ok(admin.get(id));
    }

    @Operation(summary = "新增上级平台", description = "注册密码加密存库；保存后立即注册")
    @PreAuthorize(MANAGE)
    @PostMapping("/upstreams")
    public ApiResponse<GbCascadeAdminService.UpstreamView> create(
            @Valid @RequestBody GbCascadeAdminService.UpstreamForm form) {
        return ApiResponse.ok(admin.create(form));
    }

    @Operation(summary = "修改上级平台", description = "密码留空表示不改；连接参数改了会先注销再重新注册")
    @PreAuthorize(MANAGE)
    @PutMapping("/upstreams/{id}")
    public ApiResponse<GbCascadeAdminService.UpstreamView> update(@PathVariable long id,
                                                                  @Valid @RequestBody GbCascadeAdminService.UpstreamForm form) {
        return ApiResponse.ok(admin.update(id, form));
    }

    @Operation(summary = "删除上级平台", description = "挂断它的点播并注销")
    @PreAuthorize(MANAGE)
    @DeleteMapping("/upstreams/{id}")
    public ApiResponse<Void> delete(@PathVariable long id) {
        admin.delete(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "启用上级平台")
    @PreAuthorize(MANAGE)
    @PostMapping("/upstreams/{id}/enable")
    public ApiResponse<GbCascadeAdminService.UpstreamView> enable(@PathVariable long id) {
        return ApiResponse.ok(admin.setEnabled(id, true));
    }

    @Operation(summary = "停用上级平台", description = "挂断它的点播并注销")
    @PreAuthorize(MANAGE)
    @PostMapping("/upstreams/{id}/disable")
    public ApiResponse<GbCascadeAdminService.UpstreamView> disable(@PathVariable long id) {
        return ApiResponse.ok(admin.setEnabled(id, false));
    }

    @Operation(summary = "目录预览", description = "按保存的配置生成报给上级的目录（新车顺带分配编码），最多返回前 limit 项")
    @PreAuthorize(VIEW)
    @GetMapping("/upstreams/{id}/catalog")
    public ApiResponse<GbCascadeAdminService.CatalogPreview> catalog(@PathVariable long id,
                                                                     @RequestParam(defaultValue = "200") int limit) {
        return ApiResponse.ok(admin.preview(id, limit));
    }

    @Operation(summary = "当前点播", description = "上级正在看的车辆通道")
    @PreAuthorize(VIEW)
    @GetMapping("/upstreams/{id}/plays")
    public ApiResponse<List<GbCascadeService.Play>> plays(@PathVariable long id) {
        return ApiResponse.ok(required().plays(id));
    }

    @Operation(summary = "结束一路点播", description = "给上级发 BYE、停推")
    @PreAuthorize(MANAGE)
    @DeleteMapping("/upstreams/{id}/plays/{callId}")
    public ApiResponse<Void> hangUp(@PathVariable long id, @PathVariable String callId) {
        required().hangUp(callId);
        return ApiResponse.ok();
    }

    @Operation(summary = "最近的 SIP 报文", description = "和这个上级往来的最近 100 条，排查对接问题用")
    @PreAuthorize(VIEW)
    @GetMapping("/upstreams/{id}/sip")
    public ApiResponse<List<GbCascadeService.SipLine>> sip(@PathVariable long id) {
        return ApiResponse.ok(required().sipLines(id));
    }

    private GbCascadeService required() {
        GbCascadeService s = service.getIfAvailable();
        if (s == null) {
            throw BizException.i18n(IntegrationError.INVALID_CONFIG, "gbcascade.disabled");
        }
        return s;
    }
}

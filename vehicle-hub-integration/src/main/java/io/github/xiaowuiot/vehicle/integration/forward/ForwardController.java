package io.github.xiaowuiot.vehicle.integration.forward;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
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

/**
 * 808 转发：一车多平台。平台代替终端向上游 808 平台注册、鉴权，转发上行，转回上游下发的指令。
 */
@Tag(name = "808 转发", description = "把终端数据原样转发给其他 808 平台（一车多平台）")
@RestController
@RequestMapping("/api/v1/forward")
@ConditionalOnHubRole(HubRole.INTEGRATION)
@PreAuthorize("hasAuthority('forward:manage')")
@RequiredArgsConstructor
public class ForwardController {

    private final ForwardTargetService service;

    @Operation(summary = "转发目标列表（含链路数、在线数）")
    @GetMapping("/targets")
    public ApiResponse<List<ForwardTargetService.View>> list() {
        return ApiResponse.ok(service.list());
    }

    @Operation(summary = "转发目标详情")
    @GetMapping("/targets/{id}")
    public ApiResponse<ForwardTargetService.View> get(@PathVariable long id) {
        return ApiResponse.ok(service.get(id));
    }

    @Operation(summary = "新建转发目标", description = "保存后立即对范围内的在线终端建立上游连接")
    @PostMapping("/targets")
    public ApiResponse<ForwardTargetService.View> create(@Valid @RequestBody ForwardTargetService.Form form) {
        return ApiResponse.ok(service.create(form));
    }

    @Operation(summary = "修改转发目标", description = "改了上游地址会清掉旧平台分配的鉴权码，所有链路重新注册")
    @PutMapping("/targets/{id}")
    public ApiResponse<ForwardTargetService.View> update(@PathVariable long id,
                                                         @Valid @RequestBody ForwardTargetService.Form form) {
        return ApiResponse.ok(service.update(id, form));
    }

    @Operation(summary = "删除转发目标")
    @DeleteMapping("/targets/{id}")
    public ApiResponse<Void> delete(@PathVariable long id) {
        service.delete(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "启用转发目标")
    @PostMapping("/targets/{id}/enable")
    public ApiResponse<ForwardTargetService.View> enable(@PathVariable long id) {
        return ApiResponse.ok(service.setEnabled(id, true));
    }

    @Operation(summary = "停用转发目标", description = "断开该目标的所有上游连接")
    @PostMapping("/targets/{id}/disable")
    public ApiResponse<ForwardTargetService.View> disable(@PathVariable long id) {
        return ApiResponse.ok(service.setEnabled(id, false));
    }

    @Operation(summary = "链路状态", description = "每台终端一条：连接、鉴权、收发计数、缓存、最近错误")
    @GetMapping("/targets/{id}/links")
    public ApiResponse<List<ForwardLinkStatus>> links(@PathVariable long id) {
        return ApiResponse.ok(service.links(id));
    }

    @Operation(summary = "重连某台终端的上游链路")
    @PostMapping("/targets/{id}/links/{terminalId}/reconnect")
    public ApiResponse<Void> reconnect(@PathVariable long id, @PathVariable String terminalId) {
        if (!service.reconnect(id, terminalId)) {
            throw BizException.notFound(Messages.get("forward.link"));
        }
        return ApiResponse.ok();
    }
}

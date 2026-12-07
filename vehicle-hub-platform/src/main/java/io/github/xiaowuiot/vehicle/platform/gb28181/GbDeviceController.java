package io.github.xiaowuiot.vehicle.platform.gb28181;

import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.gb28181.GbServerStatus;
import io.github.xiaowuiot.vehicle.core.gb28181.GbSignaling;
import io.github.xiaowuiot.vehicle.platform.audit.Audited;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.github.xiaowuiot.vehicle.platform.gb28181.GbDeviceService.BindRequest;
import io.github.xiaowuiot.vehicle.platform.gb28181.GbDeviceService.ChannelView;
import io.github.xiaowuiot.vehicle.platform.gb28181.GbDeviceService.DeviceForm;
import io.github.xiaowuiot.vehicle.platform.gb28181.GbDeviceService.DeviceQuery;
import io.github.xiaowuiot.vehicle.platform.gb28181.GbDeviceService.DeviceView;
import io.github.xiaowuiot.vehicle.platform.gb28181.GbDeviceService.PtzRequest;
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
import java.util.Map;

/**
 * 国标设备、通道：台账、通道绑车辆、云台控制、刷新目录。实时视频的播放地址在媒体模块（/api/v1/video/gb28181/play）。
 */
@Tag(name = "国标设备", description = "GB/T 28181 设备（车载云台、球机、NVR）和通道")
@RestController
@RequestMapping("/api/v1/gb28181")
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class GbDeviceController {

    private final GbDeviceService service;
    private final ObjectProvider<GbSignaling> signaling;

    @Operation(summary = "SIP 服务状态", description = "「国标接入」页面用：生效的设置（系统设置 + 配置文件）、实际端口、在线设备数、"
            + "是否需要重启；默认密码只返回是否已设置。本节点没有接入角色时 running 为 false、其余为空")
    @PreAuthorize("hasAuthority('setting:manage') or hasAuthority('device:view')")
    @GetMapping("/server")
    public ApiResponse<GbServerStatus> server() {
        GbSignaling s = signaling.getIfAvailable();
        return ApiResponse.ok(s == null ? null : s.status().orElse(null));
    }

    @Operation(summary = "国标设备列表", description = "关键字匹配设备编码、名称、厂商、型号；online 按当前在线状态过滤")
    @PreAuthorize("hasAuthority('device:view')")
    @GetMapping("/devices")
    public ApiResponse<PageResult<DeviceView>> page(DeviceQuery query, PageQuery page) {
        return ApiResponse.ok(service.page(query, page));
    }

    @Operation(summary = "国标设备详情")
    @PreAuthorize("hasAuthority('device:view')")
    @GetMapping("/devices/{id}")
    public ApiResponse<DeviceView> get(@PathVariable long id) {
        return ApiResponse.ok(service.get(id));
    }

    @Operation(summary = "登记国标设备", description = "密码不填用「国标接入」里的默认密码")
    @PreAuthorize("hasAuthority('device:manage')")
    @Audited(module = "device", action = "登记国标设备", target = "#form.deviceId()")
    @PostMapping("/devices")
    public ApiResponse<Long> create(@Valid @RequestBody DeviceForm form) {
        return ApiResponse.ok(service.create(form));
    }

    @Operation(summary = "修改国标设备", description = "密码不填保持不变；停用或改密码后设备会被要求重新注册")
    @PreAuthorize("hasAuthority('device:manage')")
    @Audited(module = "device", action = "修改国标设备", target = "#form.deviceId()")
    @PutMapping("/devices/{id}")
    public ApiResponse<Void> update(@PathVariable long id, @Valid @RequestBody DeviceForm form) {
        service.update(id, form);
        return ApiResponse.ok();
    }

    @Operation(summary = "删除国标设备", description = "连同通道和通道的车辆绑定一起删")
    @PreAuthorize("hasAuthority('device:manage')")
    @Audited(module = "device", action = "删除国标设备", target = "#id")
    @DeleteMapping("/devices/{id}")
    public ApiResponse<Void> delete(@PathVariable long id) {
        service.delete(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "刷新目录", description = "让设备重新上报目录和设备信息，结果异步入库")
    @PreAuthorize("hasAuthority('device:view')")
    @PostMapping("/devices/{id}/refresh")
    public ApiResponse<Void> refresh(@PathVariable long id) {
        service.refreshCatalog(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "设备的通道")
    @PreAuthorize("hasAuthority('device:view')")
    @GetMapping("/devices/{id}/channels")
    public ApiResponse<List<ChannelView>> channels(@PathVariable long id) {
        return ApiResponse.ok(service.channels(id));
    }

    @Operation(summary = "车辆绑定的国标通道", description = "车辆视频页里和 1078 通道一起显示")
    @PreAuthorize("hasAuthority('video:live') or hasAuthority('device:view')")
    @GetMapping("/channels")
    public ApiResponse<List<ChannelView>> channelsOfVehicle(@RequestParam long vehicleId) {
        return ApiResponse.ok(service.channelsOfVehicle(vehicleId));
    }

    @Operation(summary = "车辆绑定的国标通道数", description = "vehicleIds 逗号分隔；没有绑定的车辆不出现")
    @PreAuthorize("hasAuthority('video:live') or hasAuthority('device:view')")
    @GetMapping("/channels/counts")
    public ApiResponse<Map<Long, Long>> channelCounts(@RequestParam List<Long> vehicleIds) {
        return ApiResponse.ok(service.channelCounts(vehicleIds.stream().limit(5000).toList()));
    }

    @Operation(summary = "通道绑定车辆", description = "绑定后作为车辆的额外视频通道；设备上报的位置记到这辆车上")
    @PreAuthorize("hasAuthority('device:manage') and hasAuthority('vehicle:manage')")
    @Audited(module = "device", action = "国标通道绑定车辆", target = "#id + ' -> ' + #req.vehicleId()")
    @PostMapping("/channels/{id}/bind")
    public ApiResponse<Void> bind(@PathVariable long id, @Valid @RequestBody BindRequest req) {
        service.bind(id, req);
        return ApiResponse.ok();
    }

    @Operation(summary = "通道解绑车辆")
    @PreAuthorize("hasAuthority('device:manage') and hasAuthority('vehicle:manage')")
    @Audited(module = "device", action = "国标通道解绑车辆", target = "#id")
    @PostMapping("/channels/{id}/unbind")
    public ApiResponse<Void> unbind(@PathVariable long id) {
        service.unbind(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "云台控制", description = "方向、变倍、聚焦、光圈；按下时发动作，松开时发 STOP。速度 1~255，默认 128")
    @PreAuthorize("hasAuthority('video:live')")
    @PostMapping("/channels/{id}/ptz")
    public ApiResponse<Void> ptz(@PathVariable long id, @Valid @RequestBody PtzRequest req) {
        service.ptz(id, req);
        return ApiResponse.ok();
    }
}

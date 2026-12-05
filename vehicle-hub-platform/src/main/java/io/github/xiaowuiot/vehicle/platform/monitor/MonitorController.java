package io.github.xiaowuiot.vehicle.platform.monitor;

import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.RawMessageLog;
import io.github.xiaowuiot.vehicle.core.geo.CoordinateSystem;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "实时监控")
@RestController
@RequestMapping("/api/v1/monitor")
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class MonitorController {

    private final MonitorService service;

    @Operation(summary = "车辆实时状态列表", description = "带最新位置；在线的排前面。coord 指定返回坐标系（默认 WGS84）")
    @PreAuthorize("hasAuthority('monitor:view')")
    @GetMapping("/vehicles")
    public ApiResponse<PageResult<MonitorService.VehicleStatusView>> vehicles(MonitorService.MonitorQuery query,
                                                                              PageQuery page) {
        return ApiResponse.ok(service.list(query, page));
    }

    @Operation(summary = "单车实时详情", description = "含全部绑定终端的状态、新能源数据、传感器值、驾驶员")
    @PreAuthorize("hasAuthority('monitor:view')")
    @GetMapping("/vehicles/{id}")
    public ApiResponse<MonitorService.VehicleDetailView> vehicle(@PathVariable long id,
                                                                 @RequestParam(required = false) CoordinateSystem coord) {
        return ApiResponse.ok(service.detail(id, coord));
    }

    @Operation(summary = "状态统计", description = "车辆总数、在线、离线、行驶、停车、报警中、从未上线")
    @PreAuthorize("hasAuthority('monitor:view')")
    @GetMapping("/summary")
    public ApiResponse<MonitorService.Summary> summary(@RequestParam(required = false) Long orgId) {
        return ApiResponse.ok(service.summary(orgId));
    }

    @Operation(summary = "在线连接", description = "接入层当前的终端连接（终端号、地址、协议版本、所在节点）")
    @PreAuthorize("hasAuthority('device:view')")
    @GetMapping("/sessions")
    public ApiResponse<PageResult<MonitorService.SessionView>> sessions(@RequestParam(required = false) String keyword,
                                                                        PageQuery page) {
        return ApiResponse.ok(service.sessions(keyword, page));
    }

    @Operation(summary = "最近报文", description = "终端最近的上下行原始报文（十六进制），排查接入问题用")
    @PreAuthorize("hasAuthority('device:view')")
    @GetMapping("/raw/{terminalId}")
    public ApiResponse<List<RawMessageLog.RawMessage>> raw(@PathVariable String terminalId,
                                                           @RequestParam(defaultValue = "100") int limit) {
        return ApiResponse.ok(service.raw(terminalId, limit));
    }
}

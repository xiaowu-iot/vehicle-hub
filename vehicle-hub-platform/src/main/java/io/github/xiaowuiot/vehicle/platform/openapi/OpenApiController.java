package io.github.xiaowuiot.vehicle.platform.openapi;

import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.common.IdGenerator;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.geo.CoordinateSystem;
import io.github.xiaowuiot.vehicle.core.geo.GeoPoint;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.core.video.VideoForwarding;
import io.github.xiaowuiot.vehicle.platform.PlatformProperties;
import io.github.xiaowuiot.vehicle.platform.gb28181.GbDeviceService;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.platform.alarm.AlarmService;
import io.github.xiaowuiot.vehicle.platform.audit.Audited;
import io.github.xiaowuiot.vehicle.platform.command.CommandJson;
import io.github.xiaowuiot.vehicle.platform.command.CommandService;
import io.github.xiaowuiot.vehicle.platform.common.DataScope;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.github.xiaowuiot.vehicle.platform.common.PlatformError;
import io.github.xiaowuiot.vehicle.platform.monitor.MonitorService;
import io.github.xiaowuiot.vehicle.platform.monitor.VehicleIndex;
import io.github.xiaowuiot.vehicle.platform.security.DataScopeResolver;
import io.github.xiaowuiot.vehicle.platform.shadow.DeviceShadow;
import io.github.xiaowuiot.vehicle.platform.shadow.ShadowService;
import io.github.xiaowuiot.vehicle.platform.track.TrackService;
import io.github.xiaowuiot.vehicle.platform.vehicle.VehicleService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 开放接口 v1：给第三方系统（行业应用、上级平台、Agent）用。令牌在拦截器里校验，数据范围是令牌的组织及下级。
 * 返回结构和后台接口一样用 {@code ApiResponse}。
 */
@Tag(name = "开放接口")
@SecurityRequirement(name = OpenApiWebConfiguration.OPEN_TOKEN)
@RestController
@RequestMapping("/open/v1")
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class OpenApiController {

    private static final long MAX_ID_SEQUENCE = (1L << 22) - 1;

    private final VehicleService vehicleService;
    private final VehicleIndex vehicleIndex;
    private final MonitorService monitor;
    private final ShadowService shadows;
    private final TrackService tracks;
    private final AlarmService alarms;
    private final CommandService commands;
    private final CommandJson commandJson;
    private final DataScopeResolver scopes;
    private final PlatformProperties props;
    private final Clock clock;
    private final AccessGuard accessGuard;
    private final DeviceDirectory deviceDirectory;
    /** 视频转发在媒体模块，本节点没启用媒体角色时没有 */
    private final ObjectProvider<VideoForwarding> videoForwarding;
    private final GbDeviceService gbDevices;

    public record OpenVehicle(long id, String plateNo, int plateColor, String vin, String vehicleType, long orgId,
                              List<String> terminalIds) {
    }

    /** @param gpsTime 定位时间；没有位置时坐标为空 */
    public record OpenPosition(long vehicleId, String plateNo, String terminalId, boolean online, Double lng,
                               Double lat, Double speed, Integer direction, Integer altitude, Instant gpsTime,
                               Boolean accOn, Long alarmFlags, Long statusFlags, Double mileage) {
    }

    /**
     * @param nextCursor 下次请求带上它；没有新数据时等于本次的 cursor
     */
    public record AlarmFeed(List<AlarmService.AlarmView> items, long nextCursor) {
    }

    @Operation(summary = "车辆列表", description = "令牌可见范围内的车辆；keyword 匹配车牌、VIN")
    @GetMapping("/vehicles")
    public ApiResponse<PageResult<OpenVehicle>> vehicles(@RequestParam(required = false) String keyword,
                                                         @RequestParam(required = false) Long orgId, PageQuery page) {
        return ApiResponse.ok(vehicleService.page(new VehicleService.VehicleQuery(keyword, orgId, null), page)
                .map(v -> new OpenVehicle(v.id(), v.plateNo(), v.plateColor(), v.vin(), v.vehicleType(), v.orgId(),
                        v.terminalIds())));
    }

    @Operation(summary = "单车实时状态", description = "在线、位置、ACC、报警位、驾驶员、各终端的传感器和新能源数据")
    @GetMapping("/vehicles/{id}/status")
    public ApiResponse<MonitorService.VehicleDetailView> status(@PathVariable long id,
                                                                @RequestParam(required = false) CoordinateSystem coord) {
        return ApiResponse.ok(monitor.detail(id, coord));
    }

    @Operation(summary = "批量最新位置", description = "vehicleIds 逗号分隔，一次最多 500 辆；不传则分页返回全部可见车辆")
    @GetMapping("/positions")
    public ApiResponse<PageResult<OpenPosition>> positions(@RequestParam(required = false) List<Long> vehicleIds,
                                                           @RequestParam(required = false) CoordinateSystem coord,
                                                           PageQuery page) {
        CoordinateSystem cs = coord == null ? CoordinateSystem.WGS84 : coord;
        if (vehicleIds == null || vehicleIds.isEmpty()) {
            return ApiResponse.ok(monitor.list(new MonitorService.MonitorQuery(null, null, null, null, null, cs), page)
                    .map(v -> new OpenPosition(v.vehicleId(), v.plateNo(), v.terminalId(), v.online(), v.lng(),
                            v.lat(), v.speed(), v.direction(), v.altitude(), v.gpsTime(), v.accOn(), v.alarmFlags(),
                            v.statusFlags(), v.mileage())));
        }
        int max = props.getOpenApi().getMaxPositions();
        if (vehicleIds.size() > max) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "platform.openapi.tooManyVehicles", max);
        }
        DataScope scope = scopes.current();
        List<OpenPosition> out = new ArrayList<>(vehicleIds.size());
        for (Long id : vehicleIds.stream().distinct().toList()) {
            var brief = vehicleIndex.get(id);
            if (brief == null || !scope.allows(brief.orgId())) {
                continue;
            }
            DeviceShadow s = shadows.primaryOf(id).orElse(null);
            out.add(position(brief, s, cs));
        }
        return ApiResponse.ok(new PageResult<>(out, out.size(), 1, Math.max(1, out.size())));
    }

    @Operation(summary = "轨迹", description = "时间为 ISO-8601，一次最多 31 天；simplify 抽稀容差（米）")
    @GetMapping("/vehicles/{id}/track")
    public ApiResponse<TrackService.TrackResult> track(
            @PathVariable long id,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) @Min(0) @Max(1000) Double simplify,
            @RequestParam(required = false) CoordinateSystem coord) {
        return ApiResponse.ok(tracks.query(id, from, to, simplify, true, coord));
    }

    @Operation(summary = "历史数据", description = "每个定位点的全部字段：轨迹字段和附加信息（油量、记录仪速度、信号、卫星数、"
            + "其余附加信息），不过滤漂移、不抽稀；时间为 ISO-8601，一次最多 31 天")
    @GetMapping("/vehicles/{id}/history")
    public ApiResponse<TrackService.HistoryResult> history(
            @PathVariable long id,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) CoordinateSystem coord) {
        return ApiResponse.ok(tracks.history(id, from, to, coord));
    }

    @Operation(summary = "报警增量拉取", description = """
            按游标拉新产生的报警：第一次 cursor=0，之后带上返回的 nextCursor。按报警 ID 升序，一次最多 500 条。
            为保证不漏，只返回几秒之前产生的报警（落库有延迟）。每条带当前状态（是否结束、处置结果）。""")
    @GetMapping("/alarms")
    public ApiResponse<AlarmFeed> alarms(@RequestParam(defaultValue = "0") long cursor,
                                         @RequestParam(defaultValue = "100") @Min(1) @Max(500) int limit,
                                         @Parameter(description = "报警类型编码，逗号分隔") @RequestParam(required = false) String types,
                                         @RequestParam(required = false) @Min(1) @Max(4) Integer minLevel) {
        List<AlarmService.AlarmView> items = alarms.feed(cursor, maxSettledId(), limit, types, minLevel);
        return ApiResponse.ok(new AlarmFeed(items, items.isEmpty() ? cursor : items.getLast().id()));
    }

    @Operation(summary = "下发指令", description = """
            需要令牌有指令权限（COMMAND）。请求体同后台 /api/v1/commands：
            {"vehicleId":123,"command":{"type":"SEND_TEXT","flags":12,"textType":1,"text":"请注意安全"}}""")
    @Audited(module = "openapi", action = "开放接口下发指令",
            target = "#result.data().terminalId() + ' ' + #result.data().commandType()")
    @PostMapping("/commands")
    public ApiResponse<CommandService.CommandView> send(
            @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    schema = @Schema(implementation = CommandService.SendRequest.class)))
            @RequestBody JsonNode body, HttpServletRequest request) {
        if (!OpenApiInterceptor.client(request).canSendCommand()) {
            throw new BizException(PlatformError.OPEN_SCOPE_DENIED);
        }
        CommandService.SendRequest req;
        try {
            req = commandJson.read(body, CommandService.SendRequest.class);
        } catch (JacksonException e) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "platform.command.badFormat");
        }
        return ApiResponse.ok(commands.send(req));
    }

    @Operation(summary = "视频播放地址（转发给第三方）", description = """
            返回流媒体服务器（ZLMediaKit）上这一路实时视频的播放地址，格式由后台「视频转发」设置决定（flv、hls、rtsp、
            rtmp、webrtc 等），地址带令牌和有效期。签发地址不会开流：第三方打开地址时平台才让终端推流，没人看后自动停，
            所以不需要单独的停止、保活接口。vehicleId 和 terminalId 二选一（vehicleId 优先）。
            国标通道：填 gbChannelId（通道编码），gbDeviceId（设备编码）可选，不填时按通道编码找设备；这时 channel 不用填。""")
    @Audited(module = "openapi", action = "开放接口获取视频地址",
            target = "#result.data().terminalId() + ' ' + (#result.data().channelId() ?: #result.data().channel())")
    @GetMapping("/video/urls")
    public ApiResponse<VideoForwarding.ForwardPlay> videoUrls(
            @Parameter(description = "车辆 ID，按车辆绑定的主终端") @RequestParam(required = false) Long vehicleId,
            @Parameter(description = "终端号") @RequestParam(required = false) String terminalId,
            @Parameter(description = "逻辑通道号（1078）", example = "1") @RequestParam(required = false) @Min(1) @Max(255) Integer channel,
            @Parameter(description = "国标通道编码") @RequestParam(required = false) String gbChannelId,
            @Parameter(description = "国标设备编码") @RequestParam(required = false) String gbDeviceId,
            HttpServletRequest request) {
        // 取地址等于授权第三方让终端推流（耗终端流量），按下发指令同等对待
        if (!OpenApiInterceptor.client(request).canSendCommand()) {
            throw new BizException(PlatformError.OPEN_SCOPE_DENIED);
        }
        VideoForwarding forwarding = videoForwarding.getIfAvailable();
        if (forwarding == null) {
            throw new BizException(PlatformError.VIDEO_FORWARD_UNAVAILABLE);
        }
        if (gbChannelId != null && !gbChannelId.isBlank()) {
            String ch = gbChannelId.strip();
            String dev = gbDeviceId != null && !gbDeviceId.isBlank() ? gbDeviceId.strip()
                    : gbDevices.deviceOfChannel(ch).orElseThrow(() -> BizException.notFound(
                    Messages.get("platform.entity.gbChannel")));
            // 设备的数据权限由实现按当前身份再检查一遍（设备编码在终端目录里解析到组织）
            return ApiResponse.ok(forwarding.issueGb28181(dev, ch));
        }
        if (channel == null) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "platform.openapi.channelRequired");
        }
        String tid;
        if (vehicleId != null) {
            accessGuard.checkVehicle(vehicleId);
            tid = deviceDirectory.findByVehicle(vehicleId).map(DeviceRef::terminalId)
                    .orElseThrow(() -> new BizException(PlatformError.VEHICLE_NOT_BOUND));
        } else if (terminalId != null && !terminalId.isBlank()) {
            tid = terminalId.strip();
        } else {
            throw BizException.i18n(CommonError.BAD_REQUEST, "platform.openapi.vehicleOrTerminalRequired");
        }
        // 终端的数据权限由实现按当前身份（开放令牌）再检查一遍
        return ApiResponse.ok(forwarding.issue(tid, channel));
    }

    /** 雪花 ID 的高位是时间：「当前时间 − 落库延迟」这一毫秒内能生成的最大 ID。 */
    private long maxSettledId() {
        long epoch = IdGenerator.timeOf(0).toEpochMilli();
        long settled = clock.millis() - props.getOpenApi().getAlarmCursorLag().toMillis() - epoch;
        return settled <= 0 ? 0 : (settled << 22) | MAX_ID_SEQUENCE;
    }

    private static OpenPosition position(VehicleIndex.VehicleBrief v, DeviceShadow s, CoordinateSystem cs) {
        Position p = s == null ? null : s.position();
        GeoPoint g = p == null || !p.located() ? null : CoordinateSystem.WGS84.convert(p.point(), cs);
        return new OpenPosition(v.id(), v.plateNo(), s == null ? null : s.terminalId(),
                s != null && s.online(), g == null ? null : g.lng(), g == null ? null : g.lat(),
                p == null ? null : p.speed(), p == null ? null : p.direction(), p == null ? null : p.altitude(),
                p == null ? null : p.gpsTime(), p == null ? null : p.accOn(), p == null ? null : p.alarmFlags(),
                p == null ? null : p.statusFlags(), p == null ? null : p.mileage());
    }
}

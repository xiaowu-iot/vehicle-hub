package io.github.xiaowuiot.vehicle.ai.tool;

import io.github.xiaowuiot.vehicle.ai.agent.ActionOutcome;
import io.github.xiaowuiot.vehicle.ai.agent.ConfirmableTool;
import io.github.xiaowuiot.vehicle.ai.agent.Schemas;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolResult;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.platform.command.CommandService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 写工具：给车辆下发常用 808 指令（点名、临时跟踪、查参数 / 属性、设限速和汇报间隔、电话回拨 / 监听、车门加解锁、终端复位）。
 * 和其他写工具一样只生成待确认动作，值班员确认（可改参数）后才经平台指令服务下发，落指令记录、按确认人查权限。
 * 恢复出厂、关机、切换服务器、升级这类不可逆或会让终端失联的操作不开放给 AI。
 */
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class SendCommandTool implements ConfirmableTool {

    public enum Kind {
        QUERY_LOCATION, TRACK_LOCATION, STOP_TRACKING, QUERY_PARAMETERS, QUERY_ATTRIBUTES, SET_SPEED_LIMIT,
        SET_REPORT_INTERVAL, CALL_BACK, LOCK_DOOR, UNLOCK_DOOR, REBOOT
    }

    /** 808 参数：最高速度（km/h） */
    static final long PARAM_MAX_SPEED = 0x0055;
    /** 808 参数：缺省时间汇报间隔（秒） */
    static final long PARAM_REPORT_INTERVAL = 0x0029;
    /** 0x8105 终端控制命令字：终端复位 */
    static final int CONTROL_RESET = 4;
    private static final Pattern PHONE = Pattern.compile("[0-9+\\-]{3,20}");

    private static final JsonNode SCHEMA = VehicleLocator.targetParams(Schemas.object())
            .enumeration("command", """
                    指令：QUERY_LOCATION 点名（立即上报位置）；TRACK_LOCATION 临时跟踪（按 intervalSeconds 间隔上报，持续 durationMinutes）；
                    STOP_TRACKING 停止临时跟踪；QUERY_PARAMETERS 查询终端全部参数；QUERY_ATTRIBUTES 查询终端属性（型号、版本等）；
                    SET_SPEED_LIMIT 设置终端最高速度（speedLimit，km/h）；SET_REPORT_INTERVAL 设置位置汇报间隔（intervalSeconds）；
                    CALL_BACK 电话回拨（phone，monitor=true 为监听）；LOCK_DOOR 车门加锁；UNLOCK_DOOR 车门解锁；REBOOT 终端复位重启""",
                    Arrays.stream(Kind.values()).map(Enum::name).toArray(String[]::new))
            .integer("intervalSeconds", "跟踪或汇报间隔（秒）", 1, 3600)
            .integer("durationMinutes", "临时跟踪持续时间（分钟），默认 10", 1, 1440)
            .integer("speedLimit", "最高速度（km/h）", 10, 200)
            .string("phone", "回拨电话号码", 20)
            .bool("monitor", "电话回拨是否为监听（只听不说），默认否")
            .require("command")
            .build();

    private final VehicleLocator locator;
    private final CommandService commands;

    @Override
    public String name() {
        return "send_command";
    }

    @Override
    public String description() {
        return "给一辆车的终端下发常用指令：点名、临时跟踪、停止跟踪、查询参数、查询属性、设置限速、设置汇报间隔、电话回拨 / 监听、"
                + "车门加锁 / 解锁、终端复位。只生成待确认动作，用户确认后才下发。";
    }

    @Override
    public JsonNode inputSchema() {
        return SCHEMA;
    }

    @Override
    public String permission() {
        return "command:send";
    }

    @Override
    public Set<String> editableFields() {
        return Set.of("intervalSeconds", "durationMinutes", "speedLimit", "phone", "monitor");
    }

    /** 卡片上只摆这条指令用得到的参数，按填写顺序。 */
    @Override
    public Set<String> editableFields(JsonNode payload) {
        Kind kind;
        try {
            kind = Kind.valueOf(payload.path("command").asString(""));
        } catch (IllegalArgumentException e) {
            return Set.of();
        }
        List<String> fields = switch (kind) {
            case TRACK_LOCATION -> List.of("intervalSeconds", "durationMinutes");
            case SET_SPEED_LIMIT -> List.of("speedLimit");
            case SET_REPORT_INTERVAL -> List.of("intervalSeconds");
            case CALL_BACK -> List.of("phone", "monitor");
            default -> List.of();
        };
        return new LinkedHashSet<>(fields);
    }

    @Override
    public ToolResult invoke(JsonNode args, ToolContext ctx) {
        Kind kind = kind(args);
        VehicleLocator.Target t = locator.locateTerminal(args);
        ObjectNode payload = JsonNodeFactory.instance.objectNode()
                .put("terminalId", t.terminalId()).put("display", t.display()).put("command", kind.name());
        if (t.vehicleId() != null) {
            payload.put("vehicleId", t.vehicleId());
        }
        for (String f : editableFields()) {
            if (args.hasNonNull(f)) {
                payload.set(f, args.get(f));
            }
        }
        command(payload);
        return new ToolResult.Proposal(title(t.display(), kind, payload), null, payload);
    }

    @Override
    public ActionOutcome perform(JsonNode payload, ToolContext ctx) {
        return CommandTools.send(commands, payload.path("terminalId").asString(), command(payload));
    }

    private static Kind kind(JsonNode args) {
        try {
            return Kind.valueOf(args.path("command").asString(""));
        } catch (IllegalArgumentException e) {
            throw BizException.badRequest(Messages.get("ai.tool.cmd.unknown", args.path("command").asString("")));
        }
    }

    /** 参数 → 设备指令；参数缺失或越界抛错（生成动作和确认执行时都校验，确认时改过的参数也逃不过）。 */
    static DeviceCommand command(JsonNode p) {
        return switch (kind(p)) {
            case QUERY_LOCATION -> new DeviceCommand.QueryLocation();
            case TRACK_LOCATION -> new DeviceCommand.TrackLocation(range(p, "intervalSeconds", 1, 3600, 10),
                    range(p, "durationMinutes", 1, 1440, 10) * 60);
            case STOP_TRACKING -> new DeviceCommand.TrackLocation(0, 0);
            case QUERY_PARAMETERS -> new DeviceCommand.QueryParameters(List.of());
            case QUERY_ATTRIBUTES -> new DeviceCommand.QueryAttributes();
            case SET_SPEED_LIMIT -> new DeviceCommand.SetParameters(
                    Map.of(PARAM_MAX_SPEED, (long) range(p, "speedLimit", 10, 200, null)));
            case SET_REPORT_INTERVAL -> new DeviceCommand.SetParameters(
                    Map.of(PARAM_REPORT_INTERVAL, (long) range(p, "intervalSeconds", 1, 3600, null)));
            case CALL_BACK -> {
                String phone = p.path("phone").asString("").strip();
                if (!PHONE.matcher(phone).matches()) {
                    throw BizException.badRequest(Messages.get("ai.tool.cmd.phone"));
                }
                yield new DeviceCommand.CallBack(p.path("monitor").asBoolean(false), phone);
            }
            case LOCK_DOOR -> new DeviceCommand.ControlVehicle(true);
            case UNLOCK_DOOR -> new DeviceCommand.ControlVehicle(false);
            case REBOOT -> new DeviceCommand.ControlTerminal(CONTROL_RESET, "");
        };
    }

    private static int range(JsonNode p, String field, int min, int max, Integer fallback) {
        if (!p.hasNonNull(field)) {
            if (fallback == null) {
                throw BizException.badRequest(Messages.get("ai.tool.cmd.required", field));
            }
            return fallback;
        }
        int v = p.get(field).asInt();
        if (v < min || v > max) {
            throw BizException.badRequest(Messages.get("ai.tool.cmd.range", field, min, max));
        }
        return v;
    }

    private static String title(String display, Kind kind, JsonNode p) {
        String key = "ai.tool.cmd.title." + kind.name();
        return switch (kind) {
            case TRACK_LOCATION -> Messages.get(key, display, p.path("intervalSeconds").asInt(10),
                    p.path("durationMinutes").asInt(10));
            case SET_SPEED_LIMIT -> Messages.get(key, display, p.path("speedLimit").asInt());
            case SET_REPORT_INTERVAL -> Messages.get(key, display, p.path("intervalSeconds").asInt());
            case CALL_BACK -> Messages.get(p.path("monitor").asBoolean(false) ? key + ".monitor" : key, display,
                    p.path("phone").asString(""));
            default -> Messages.get(key, display);
        };
    }
}

package io.github.xiaowuiot.vehicle.platform.command;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.jsontype.NamedType;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 指令的 JSON 多态映射：{@code {"type":"SEND_TEXT","flags":12,"textType":1,"text":"..."}} → core 的 {@link DeviceCommand} record。
 * <p>
 * 用一个专用的 JsonMapper（全局 Mapper 的副本加 mixin），不改全局配置：别的模块序列化 DeviceCommand 时不受影响。
 * 视频类指令（0x9101 等）归媒体模块，协议特有的 {@code Raw} 不开放给页面，都不在这里登记，传了会被拒绝。
 */
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
public class CommandJson {

    /** 页面可下发的指令：类型名 → record。新增指令在这里登记一行。 */
    public enum Type {
        QUERY_LOCATION(DeviceCommand.QueryLocation.class),
        TRACK_LOCATION(DeviceCommand.TrackLocation.class),
        SEND_TEXT(DeviceCommand.SendText.class),
        QUERY_PARAMETERS(DeviceCommand.QueryParameters.class),
        SET_PARAMETERS(DeviceCommand.SetParameters.class),
        QUERY_ATTRIBUTES(DeviceCommand.QueryAttributes.class),
        QUERY_AV_ATTRIBUTES(DeviceCommand.QueryAvAttributes.class),
        CONTROL_TERMINAL(DeviceCommand.ControlTerminal.class),
        CONTROL_VEHICLE(DeviceCommand.ControlVehicle.class),
        CALL_BACK(DeviceCommand.CallBack.class),
        CONFIRM_ALARM(DeviceCommand.ConfirmAlarm.class),
        TAKE_PHOTO(DeviceCommand.TakePhoto.class),
        COLLECT_RECORDER(DeviceCommand.CollectRecorder.class),
        UPGRADE(DeviceCommand.Upgrade.class),
        SET_AREAS(DeviceCommand.SetAreas.class),
        DELETE_AREAS(DeviceCommand.DeleteAreas.class);

        final Class<? extends DeviceCommand> recordType;

        Type(Class<? extends DeviceCommand> recordType) {
            this.recordType = recordType;
        }

        public static Optional<Type> of(DeviceCommand command) {
            return Arrays.stream(values()).filter(t -> t.recordType == command.getClass()).findFirst();
        }
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "type")
    interface DeviceCommandMixin {
        @JsonIgnore
        String displayName();
    }

    /** 这两个指令的 record 自己有 type 分量，和类型标识冲突，改名。 */
    interface SendTextMixin {
        @JsonProperty("textType")
        int type();
    }

    interface UpgradeMixin {
        @JsonProperty("upgradeType")
        int type();
    }

    /** 参数值是 Object，按参数 ID 还原成数字、字符串、原始字节或 1078 结构，见 {@link SetParametersConverter}。 */
    @JsonDeserialize(converter = SetParametersConverter.class)
    interface SetParametersMixin {
    }

    private final JsonMapper mapper;

    public CommandJson(JsonMapper json) {
        this.mapper = json.rebuild()
                .addMixIn(DeviceCommand.class, DeviceCommandMixin.class)
                .addMixIn(DeviceCommand.SendText.class, SendTextMixin.class)
                .addMixIn(DeviceCommand.Upgrade.class, UpgradeMixin.class)
                .addMixIn(DeviceCommand.SetParameters.class, SetParametersMixin.class)
                .registerSubtypes(Arrays.stream(Type.values()).map(t -> new NamedType(t.recordType, t.name()))
                        .toArray(NamedType[]::new))
                .build();
    }

    public <T> T read(JsonNode node, Class<T> type) {
        return mapper.treeToValue(node, type);
    }

    public String write(Object value) {
        return mapper.writeValueAsString(value);
    }

    /** 指令记录里存的内容：升级包只记大小，不存固件本身。 */
    public String payload(DeviceCommand command) {
        return switch (command) {
            case DeviceCommand.Upgrade u -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("type", Type.UPGRADE.name());
                m.put("upgradeType", u.type());
                m.put("makerId", u.makerId());
                m.put("version", u.version());
                m.put("firmwareBytes", u.firmware().length);
                yield mapper.writeValueAsString(m);
            }
            default -> mapper.writeValueAsString(command);
        };
    }
}

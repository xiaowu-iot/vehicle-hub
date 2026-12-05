package io.github.xiaowuiot.vehicle.platform.command;

import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.AvParameters;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.Channel;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.ChannelList;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.SleepWakeup;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.StreamSettings;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.WakePeriod;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 指令 JSON：设置参数时按参数 ID 还原值的类型，序列化出来的格式能原样读回（查询应答改完直接提交）。
 */
class CommandJsonTest {

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final CommandJson commandJson = new CommandJson(mapper);

    private DeviceCommand read(String json) {
        JsonNode node = mapper.readTree("{\"terminalId\":\"13800000000\",\"command\":" + json + "}");
        return commandJson.read(node, CommandService.SendRequest.class).command();
    }

    @Test
    void setParametersRestoresValueTypesById() {
        DeviceCommand command = read("""
                {"type":"SET_PARAMETERS","parameters":{
                  "1": 60,
                  "0x0013": "jt.example.com:7808",
                  "61441": {"hex": "0a0b"},
                  "117": {"live": {"encodingMode":0,"resolution":1,"keyFrameInterval":25,"frameRate":15,"bitrate":512},
                          "storage": {"encodingMode":1,"resolution":6,"keyFrameInterval":50,"frameRate":25,"bitrate":2048},
                          "osd": 7, "audioOutput": true},
                  "118": {"channels": [{"physical":1,"logical":1,"type":0,"ptz":false}]},
                  "124": {"modes":2,"conditions":0,"days":127,"periods":[{"enabled":true,"start":"07:30","end":"09:00"}]}
                }}""");

        assertThat(command).isInstanceOfSatisfying(DeviceCommand.SetParameters.class, s -> assertThat(s.parameters())
                .containsEntry(0x0001L, 60L)
                .containsEntry(0x0013L, "jt.example.com:7808")
                .containsEntry(0xF001L, new ParameterValue.Bytes("0A0B"))
                .containsEntry(0x0075L, new AvParameters(new StreamSettings(0, 1, 25, 15, 512),
                        new StreamSettings(1, 6, 50, 25, 2048), 7, true))
                .containsEntry(0x0076L, new ChannelList(List.of(new Channel(1, 1, Channel.AUDIO_VIDEO, false))))
                .containsEntry(0x007CL, new SleepWakeup(2, 0, 127, List.of(new WakePeriod(true, "07:30", "09:00")))));
    }

    @Test
    void serializedParametersCanBeReadBack() {
        Map<Long, Object> values = new LinkedHashMap<>();
        values.put(0x0001L, 30L);
        values.put(0x0083L, "粤B12345");
        values.put(0xF001L, new ParameterValue.Bytes("0102"));
        values.put(0x007BL, new ParameterValue.ImageAnalysis(45, 3));
        var original = new DeviceCommand.SetParameters(values);

        assertThat(read(commandJson.payload(original))).isEqualTo(original);
    }

    @Test
    void queryAvAttributesIsSendable() {
        assertThat(read("{\"type\":\"QUERY_AV_ATTRIBUTES\"}")).isInstanceOf(DeviceCommand.QueryAvAttributes.class);
        assertThat(CommandJson.Type.of(new DeviceCommand.QueryAvAttributes())).contains(CommandJson.Type.QUERY_AV_ATTRIBUTES);
    }

    @Test
    void invalidValuesAreRejected() {
        // 核载人数超出 BYTE
        assertThatThrownBy(() -> read("""
                {"type":"SET_PARAMETERS","parameters":{"123": {"passengerLimit": 300, "fatigueThreshold": 1}}}"""))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> read("""
                {"type":"SET_PARAMETERS","parameters":{"1": [1, 2]}}""")).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> read("""
                {"type":"SET_PARAMETERS","parameters":{"61441": {"hex": "0G"}}}""")).isInstanceOf(RuntimeException.class);
    }
}

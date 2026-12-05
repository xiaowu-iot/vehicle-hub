package io.github.xiaowuiot.vehicle.ai.tool;

import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * AI 常用指令：参数到设备指令的映射和校验（确认时改过的参数同样要过校验）。
 */
class SendCommandToolTest {

    private final JsonMapper json = JsonMapper.builder().build();

    private DeviceCommand cmd(String payload) {
        return SendCommandTool.command(json.readTree(payload));
    }

    @Test
    void mapsCommands() {
        assertThat(cmd("{\"command\":\"QUERY_LOCATION\"}")).isInstanceOf(DeviceCommand.QueryLocation.class);
        assertThat(cmd("{\"command\":\"TRACK_LOCATION\",\"intervalSeconds\":5,\"durationMinutes\":3}"))
                .isEqualTo(new DeviceCommand.TrackLocation(5, 180));
        assertThat(cmd("{\"command\":\"TRACK_LOCATION\"}")).as("缺省 10 秒、10 分钟")
                .isEqualTo(new DeviceCommand.TrackLocation(10, 600));
        assertThat(cmd("{\"command\":\"STOP_TRACKING\"}")).isEqualTo(new DeviceCommand.TrackLocation(0, 0));
        assertThat(cmd("{\"command\":\"SET_SPEED_LIMIT\",\"speedLimit\":80}")).isInstanceOfSatisfying(
                DeviceCommand.SetParameters.class,
                s -> assertThat(s.parameters()).containsEntry(SendCommandTool.PARAM_MAX_SPEED, 80L));
        assertThat(cmd("{\"command\":\"SET_REPORT_INTERVAL\",\"intervalSeconds\":30}")).isInstanceOfSatisfying(
                DeviceCommand.SetParameters.class,
                s -> assertThat(s.parameters()).containsEntry(SendCommandTool.PARAM_REPORT_INTERVAL, 30L));
        assertThat(cmd("{\"command\":\"CALL_BACK\",\"phone\":\"13800138000\",\"monitor\":true}"))
                .isEqualTo(new DeviceCommand.CallBack(true, "13800138000"));
        assertThat(cmd("{\"command\":\"LOCK_DOOR\"}")).isEqualTo(new DeviceCommand.ControlVehicle(true));
        assertThat(cmd("{\"command\":\"UNLOCK_DOOR\"}")).isEqualTo(new DeviceCommand.ControlVehicle(false));
        assertThat(cmd("{\"command\":\"REBOOT\"}")).isEqualTo(new DeviceCommand.ControlTerminal(4, ""));
    }

    @Test
    void validatesParameters() {
        assertThatThrownBy(() -> cmd("{\"command\":\"SET_SPEED_LIMIT\"}")).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> cmd("{\"command\":\"SET_SPEED_LIMIT\",\"speedLimit\":500}"))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> cmd("{\"command\":\"CALL_BACK\",\"phone\":\"abc\"}")).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> cmd("{\"command\":\"FACTORY_RESET\"}")).as("恢复出厂不开放")
                .isInstanceOf(BizException.class);
    }

    @Test
    void schemaOffersOnlySafeCommands() {
        JsonNode values = new SendCommandTool(null, null).inputSchema().at("/properties/command/enum");
        assertThat(values.toString()).contains("REBOOT", "LOCK_DOOR").doesNotContain("FACTORY", "SHUTDOWN", "UPGRADE");
    }

    @Test
    void cardShowsOnlyFieldsTheCommandUses() {
        SendCommandTool tool = new SendCommandTool(null, null);
        assertThat(tool.editableFields(json.readTree("{\"command\":\"TRACK_LOCATION\"}")))
                .containsExactly("intervalSeconds", "durationMinutes");
        assertThat(tool.editableFields(json.readTree("{\"command\":\"SET_SPEED_LIMIT\"}"))).containsExactly("speedLimit");
        assertThat(tool.editableFields(json.readTree("{\"command\":\"CALL_BACK\"}"))).containsExactly("phone", "monitor");
        assertThat(tool.editableFields(json.readTree("{\"command\":\"REBOOT\"}"))).isEmpty();
        assertThat(tool.editableFields(json.readTree("{}"))).isEmpty();
    }

    @Test
    void acceptsValuesEditedOnTheCardAsText() {
        assertThat(cmd("{\"command\":\"TRACK_LOCATION\",\"intervalSeconds\":\"15\",\"durationMinutes\":\"2\"}"))
                .isEqualTo(new DeviceCommand.TrackLocation(15, 120));
        assertThat(cmd("{\"command\":\"CALL_BACK\",\"phone\":\"13800138000\",\"monitor\":\"true\"}"))
                .isEqualTo(new DeviceCommand.CallBack(true, "13800138000"));
    }
}

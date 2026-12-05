package io.github.xiaowuiot.vehicle.platform.alarm;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 规则参数的 JSON 多态：存库和接口都靠它。
 */
class RuleParamsJsonTest {

    final JsonMapper json = JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

    @Test
    void roundTrip() {
        RuleParams p = json.readValue("{\"type\":\"OVERSPEED\",\"speedLimit\":80,\"durationSeconds\":10}",
                RuleParams.class);
        assertThat(p).isEqualTo(new RuleParams.Overspeed(80, false, 10));
        String text = json.writeValueAsString(p);
        assertThat(text).contains("\"type\":\"OVERSPEED\"");
        assertThat(json.readValue(text, RuleParams.class)).isEqualTo(p);

        RuleParams fence = new RuleParams.FenceInOut(Set.of(1L, 2L), true, false);
        assertThat(json.readValue(json.writeValueAsString(fence), RuleParams.class)).isEqualTo(fence);
        // 默认值
        assertThat(json.readValue("{\"type\":\"FATIGUE\"}", RuleParams.class))
                .isEqualTo(new RuleParams.Fatigue(240, 20, 5.0));
    }

    @Test
    void formWithParams() {
        RuleService.RuleForm form = json.readValue("{\"name\":\"限速\",\"params\":{\"type\":\"OVERSPEED\","
                + "\"speedLimit\":80,\"durationSeconds\":10},\"vehicleIds\":[1],\"level\":3}", RuleService.RuleForm.class);
        assertThat(form.params()).isInstanceOf(RuleParams.Overspeed.class);
    }
}

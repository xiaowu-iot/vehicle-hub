package io.github.xiaowuiot.vehicle.ai;

import io.github.xiaowuiot.vehicle.ai.agent.AiSecurity;
import io.github.xiaowuiot.vehicle.ai.agent.Invocation;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolInvoker;
import io.github.xiaowuiot.vehicle.ai.agent.ToolSource;
import io.github.xiaowuiot.vehicle.ai.tool.AlarmStatsTool;
import io.github.xiaowuiot.vehicle.core.model.AlarmInfo;
import io.github.xiaowuiot.vehicle.platform.alarm.AlarmRecord;
import io.github.xiaowuiot.vehicle.platform.alarm.AlarmRecordRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.node.JsonNodeFactory;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 报警统计工具：数据库分组算排名，按车辆汇总时附带每辆车最多的报警类型。
 * 数据放在一个没有别的测试数据的时间段里，结果只看这几条。
 */
class AlarmStatsToolTest extends AiIntegrationTestSupport {

    @Autowired
    ToolInvoker invoker;
    @Autowired
    AlarmRecordRepository alarms;

    private void alarm(long vehicleId, String plate, String type, String typeName, Instant at) {
        AlarmRecord a = new AlarmRecord();
        a.setTerminalId("1390000" + vehicleId);
        a.setVehicleId(vehicleId);
        a.setPlateNo(plate);
        a.setSource(AlarmInfo.Source.TERMINAL);
        a.setAlarmType(type);
        a.setTypeName(typeName);
        a.setLevel(2);
        a.setStateKey("stats-test-" + vehicleId + "-" + type + "-" + at.toEpochMilli());
        a.setStartedAt(at);
        alarms.save(a);
    }

    private Invocation stats(String groupBy) {
        return AiSecurity.runAs(adminAuth(), () -> invoker.invoke("alarm_stats", JsonNodeFactory.instance.objectNode()
                        .put("groupBy", groupBy).put("from", "2020-03-01T00:00:00Z").put("to", "2020-03-02T00:00:00Z"),
                ToolContext.current(ToolSource.AGENT, null, true)));
    }

    @Test
    void ranksVehiclesAndBreaksDownTheirAlarmTypes() {
        Instant day = Instant.parse("2020-03-01T02:00:00Z");
        alarm(880001, "粤T00001", "OVERSPEED", "超速报警", day);
        alarm(880001, "粤T00001", "OVERSPEED", "超速报警", day.plusSeconds(60));
        alarm(880001, "粤T00001", "FATIGUE", "疲劳驾驶报警", day.plusSeconds(120));
        alarm(880002, "粤T00002", "FATIGUE", "疲劳驾驶报警", day.plusSeconds(180));

        Invocation byVehicle = stats("VEHICLE");
        assertThat(byVehicle.error()).as(byVehicle.summary()).isFalse();
        AlarmStatsTool.Result r = (AlarmStatsTool.Result) byVehicle.data();
        assertThat(r.total()).isEqualTo(4);
        assertThat(r.groups()).isEqualTo(2);
        assertThat(r.items().get(0).name()).isEqualTo("粤T00001");
        assertThat(r.items().get(0).count()).isEqualTo(3);
        assertThat(r.items().get(0).topTypes().get(0).count()).isEqualTo(2);
        assertThat(r.items().get(1).name()).isEqualTo("粤T00002");

        AlarmStatsTool.Result byType = (AlarmStatsTool.Result) stats("TYPE").data();
        assertThat(byType.items()).extracting(AlarmStatsTool.Item::count).containsExactly(2L, 2L);
        assertThat(byType.items()).allSatisfy(i -> assertThat(i.topTypes()).isEmpty());
    }
}

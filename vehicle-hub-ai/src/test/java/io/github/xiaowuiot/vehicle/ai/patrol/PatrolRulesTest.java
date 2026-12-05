package io.github.xiaowuiot.vehicle.ai.patrol;

import io.github.xiaowuiot.vehicle.ai.AiProperties;
import io.github.xiaowuiot.vehicle.ai.tool.RestartJt809LinkTool;
import io.github.xiaowuiot.vehicle.ai.tool.SetPushTargetEnabledTool;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PatrolRulesTest {

    private final AiProperties.Patrol cfg = new AiProperties.Patrol();
    private final Instant now = Instant.parse("2026-12-05T08:00:00Z");

    private PatrolRules.Input input(PatrolRules.OnlineSnapshot cur, PatrolRules.OnlineSnapshot prev,
                                    List<PatrolRules.ModelOffline> models, List<PatrolRules.PushTargetState> push,
                                    List<PatrolRules.LinkState> links, List<PatrolRules.BusState> bus, PatrolRules.DiskState disk) {
        return new PatrolRules.Input(now, cur, prev, models, push, links, bus, disk);
    }

    @Test
    void healthyPlatformHasNoFindings() {
        var findings = PatrolRules.evaluate(input(new PatrolRules.OnlineSnapshot(100, 90, now),
                new PatrolRules.OnlineSnapshot(100, 92, now.minusSeconds(600)), List.of(),
                List.of(new PatrolRules.PushTargetState(1, "hook", true, "CLOSED", 0, 0, 0, null)),
                List.of(new PatrolRules.LinkState(1, "省平台", true, true, true, null, null)),
                List.of(new PatrolRules.BusState("track", 0, 0, 3)), new PatrolRules.DiskState("/data", 50, 100)), cfg);
        assertThat(findings).isEmpty();
    }

    @Test
    void detectsEveryProblemAndSuggestsActions() {
        var findings = PatrolRules.evaluate(input(new PatrolRules.OnlineSnapshot(100, 40, now),
                new PatrolRules.OnlineSnapshot(100, 90, now.minusSeconds(600)),
                List.of(new PatrolRules.ModelOffline(5L, "某厂 T1", 8, 20)),
                List.of(new PatrolRules.PushTargetState(3, "下游", true, "OPEN", 7, 12, 10, "connect timed out")),
                List.of(new PatrolRules.LinkState(4, "省平台", true, true, false, "登录被拒", null)),
                List.of(new PatrolRules.BusState("push", 50, 2, 8000)), new PatrolRules.DiskState("/data", 3, 100)), cfg);

        assertThat(findings).extracting(PatrolRules.Finding::code).contains("ONLINE_DROP", "MODEL_BATCH_OFFLINE",
                "PUSH_FAILING", "PUSH_DEAD_LETTERS", "JT809_LINK_DOWN", "BUS_DROPPED", "BUS_FAILED", "DISK_LOW");
        assertThat(findings.getFirst().severity()).isEqualTo(PatrolRules.Severity.CRITICAL);
        assertThat(findings).flatExtracting(PatrolRules.Finding::suggestions).extracting(PatrolRules.Suggestion::tool)
                .containsExactlyInAnyOrder(SetPushTargetEnabledTool.NAME, RestartJt809LinkTool.NAME);
        assertThat(findings).flatExtracting(PatrolRules.Finding::suggestions).extracting(PatrolRules.Suggestion::refKey)
                .contains("patrol:set_push_target_enabled:3", "patrol:restart_jt809_link:4");
    }

    @Test
    void firstRunAndSmallFleetsDoNotJudgeOnlineRate() {
        assertThat(PatrolRules.evaluate(input(new PatrolRules.OnlineSnapshot(100, 10, now), null, List.of(), List.of(),
                List.of(), List.of(), null), cfg)).isEmpty();
        assertThat(PatrolRules.evaluate(input(new PatrolRules.OnlineSnapshot(5, 0, now),
                new PatrolRules.OnlineSnapshot(5, 5, now.minusSeconds(600)), List.of(), List.of(), List.of(), List.of(), null),
                cfg)).isEmpty();
    }

    @Test
    void disabledTargetsAndLinksAreIgnored() {
        assertThat(PatrolRules.evaluate(input(null, null, List.of(),
                List.of(new PatrolRules.PushTargetState(3, "停用的", false, "OPEN", 9, 0, 0, null)),
                List.of(new PatrolRules.LinkState(4, "停用的", false, false, false, null, null)), List.of(), null), cfg)).isEmpty();
    }
}

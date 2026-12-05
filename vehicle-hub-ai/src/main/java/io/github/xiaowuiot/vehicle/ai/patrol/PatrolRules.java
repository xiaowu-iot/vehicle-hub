package io.github.xiaowuiot.vehicle.ai.patrol;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.AiProperties;
import io.github.xiaowuiot.vehicle.ai.tool.RestartJt809LinkTool;
import io.github.xiaowuiot.vehicle.ai.tool.SetPushTargetEnabledTool;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 运维值守的规则（纯函数）：输入一次巡检采集到的快照，输出发现的问题和建议执行的动作。
 * 判断全部由规则完成；模型只在之后做归因和写处置建议，没配模型时规则结论照样可用。
 */
public final class PatrolRules {

    private PatrolRules() {
    }

    public enum Severity {INFO, WARN, CRITICAL}

    /**
     * 一次巡检采集到的数据。
     *
     * @param previous 上次巡检时的在线情况，第一次巡检为空
     */
    public record Input(Instant now, OnlineSnapshot online, OnlineSnapshot previous, List<ModelOffline> modelOffline,
                        List<PushTargetState> pushTargets, List<LinkState> links, List<BusState> bus, DiskState disk) {

        public Input {
            modelOffline = modelOffline == null ? List.of() : List.copyOf(modelOffline);
            pushTargets = pushTargets == null ? List.of() : List.copyOf(pushTargets);
            links = links == null ? List.of() : List.copyOf(links);
            bus = bus == null ? List.of() : List.copyOf(bus);
        }
    }

    public record OnlineSnapshot(int total, int online, Instant at) {
        public double ratio() {
            return total == 0 ? 0 : (double) online / total;
        }
    }

    /**
     * @param offlineStill   本周期内掉线且仍未恢复的终端数
     * @param totalTerminals 这个型号的终端总数
     */
    public record ModelOffline(Long modelId, String modelName, int offlineStill, long totalTerminals) {
    }

    /**
     * @param deadLettersBefore 上次巡检时的死信数，第一次为 -1
     */
    public record PushTargetState(long id, String name, boolean enabled, String breaker, int consecutiveFailures,
                                  long deadLetters, long deadLettersBefore, String lastError) {
    }

    public record LinkState(long id, String name, boolean enabled, boolean running, boolean loggedIn, String lastError,
                            String startError) {
    }

    /**
     * @param droppedDelta 本周期内丢弃的事件数
     * @param failedDelta  本周期内处理失败的次数
     */
    public record BusState(String name, long droppedDelta, long failedDelta, int queued) {
    }

    public record DiskState(String path, long usable, long total) {
        public double freeRatio() {
            return total <= 0 ? 1 : (double) usable / total;
        }
    }

    /**
     * 建议执行的动作，会变成待确认动作。
     *
     * @param refKey 去重键：同一件事还没处理完时不重复生成
     */
    public record Suggestion(String tool, String title, JsonNode args, String refKey) {
    }

    public record Finding(String code, Severity severity, String title, String detail, List<Suggestion> suggestions) {
        public Finding {
            suggestions = suggestions == null ? List.of() : List.copyOf(suggestions);
        }
    }

    public static List<Finding> evaluate(Input in, AiProperties.Patrol cfg) {
        List<Finding> out = new ArrayList<>();
        online(in, cfg, out);
        for (ModelOffline m : in.modelOffline()) {
            if (m.offlineStill() >= cfg.getBatchOfflineMin()) {
                out.add(new Finding("MODEL_BATCH_OFFLINE", Severity.WARN,
                        Messages.get("ai.patrol.MODEL_BATCH_OFFLINE.title").formatted(m.modelName(), m.offlineStill()),
                        Messages.get("ai.patrol.MODEL_BATCH_OFFLINE.detail")
                                .formatted(m.offlineStill(), m.totalTerminals()), null));
            }
        }
        for (PushTargetState t : in.pushTargets()) {
            push(t, cfg, out);
        }
        for (LinkState l : in.links()) {
            if (l.enabled() && (!l.running() || !l.loggedIn())) {
                var args = JsonNodeFactory.instance.objectNode().put("linkId", l.id());
                out.add(new Finding("JT809_LINK_DOWN", Severity.CRITICAL, Messages.get("ai.patrol.JT809_LINK_DOWN.title").formatted(l.name(),
                        Messages.get(l.running() ? "ai.patrol.link.notLoggedIn" : "ai.patrol.link.notRunning")),
                        firstNonBlank(l.startError(), l.lastError(), Messages.get("ai.patrol.noError")),
                        List.of(new Suggestion(RestartJt809LinkTool.NAME, Messages.get("ai.patrol.JT809_LINK_DOWN.suggestion", l.name()), args,
                                "patrol:" + RestartJt809LinkTool.NAME + ":" + l.id()))));
            }
        }
        for (BusState b : in.bus()) {
            if (b.droppedDelta() > 0) {
                out.add(new Finding("BUS_DROPPED", b.droppedDelta() > 1000 ? Severity.CRITICAL : Severity.WARN,
                        Messages.get("ai.patrol.BUS_DROPPED.title").formatted(b.name(), b.droppedDelta()),
                        Messages.get("ai.patrol.BUS_DROPPED.detail")
                                .formatted(b.queued()), null));
            }
            if (b.failedDelta() > 0) {
                out.add(new Finding("BUS_FAILED", Severity.WARN,
                        Messages.get("ai.patrol.BUS_FAILED.title").formatted(b.name(), b.failedDelta()), Messages.get("ai.patrol.BUS_FAILED.detail"), null));
            }
        }
        if (in.disk() != null && in.disk().total() > 0) {
            double free = in.disk().freeRatio();
            if (free < cfg.getDiskMinFreeRatio()) {
                out.add(new Finding("DISK_LOW", free < cfg.getDiskMinFreeRatio() / 2 ? Severity.CRITICAL : Severity.WARN,
                        Messages.get("ai.patrol.DISK_LOW.title").formatted(free * 100),
                        Messages.get("ai.patrol.DISK_LOW.detail").formatted(in.disk().path(),
                                bytes(in.disk().usable()), bytes(in.disk().total())), null));
            }
        }
        out.sort(Comparator.comparing((Finding f) -> f.severity().ordinal()).reversed());
        return out;
    }

    private static void online(Input in, AiProperties.Patrol cfg, List<Finding> out) {
        OnlineSnapshot cur = in.online();
        OnlineSnapshot prev = in.previous();
        if (cur == null || prev == null || cur.total() < cfg.getMinVehicles() || prev.total() == 0) {
            return;
        }
        double drop = prev.ratio() - cur.ratio();
        if (drop >= cfg.getOnlineDropRatio()) {
            out.add(new Finding("ONLINE_DROP", drop >= cfg.getOnlineDropRatio() * 2 ? Severity.CRITICAL : Severity.WARN,
                    Messages.get("ai.patrol.ONLINE_DROP.title").formatted(prev.ratio() * 100, cur.ratio() * 100),
                    Messages.get("ai.patrol.ONLINE_DROP.detail")
                            .formatted(prev.at(), prev.online(), prev.total(), cur.online(), cur.total()), null));
        }
    }

    private static void push(PushTargetState t, AiProperties.Patrol cfg, List<Finding> out) {
        if (!t.enabled()) {
            return;
        }
        boolean open = "OPEN".equals(t.breaker()) || "HALF_OPEN".equals(t.breaker());
        if (open || t.consecutiveFailures() >= cfg.getPushFailureThreshold()) {
            var args = JsonNodeFactory.instance.objectNode().put("targetId", t.id()).put("enabled", false)
                    .put("reason", Messages.get("ai.patrol.reason"));
            out.add(new Finding("PUSH_FAILING", Severity.WARN,
                    Messages.get("ai.patrol.PUSH_FAILING.title").formatted(t.name(), open ? Messages.get("ai.patrol.push.open") : Messages.get("ai.patrol.push.failures").formatted(t.consecutiveFailures())),
                    Messages.get("ai.patrol.PUSH_FAILING.detail", firstNonBlank(t.lastError(), Messages.get("ai.patrol.noneText"))),
                    List.of(new Suggestion(SetPushTargetEnabledTool.NAME, Messages.get("ai.patrol.PUSH_FAILING.suggestion", t.name()), args,
                            "patrol:" + SetPushTargetEnabledTool.NAME + ":" + t.id()))));
        }
        if (t.deadLettersBefore() >= 0 && t.deadLetters() > t.deadLettersBefore()) {
            out.add(new Finding("PUSH_DEAD_LETTERS", Severity.WARN,
                    Messages.get("ai.patrol.PUSH_DEAD_LETTERS.title").formatted(t.name(), t.deadLetters() - t.deadLettersBefore()),
                    Messages.get("ai.patrol.PUSH_DEAD_LETTERS.detail").formatted(t.deadLetters()), null));
        }
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return "";
    }

    static String bytes(long n) {
        if (n >= 1L << 30) {
            return "%.1f GB".formatted(n / (double) (1L << 30));
        }
        return "%.1f MB".formatted(n / (double) (1L << 20));
    }
}

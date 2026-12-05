package io.github.xiaowuiot.vehicle.ai.assist.diagnosis;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.assist.diagnosis.Diagnosis.Finding;
import io.github.xiaowuiot.vehicle.ai.assist.diagnosis.Diagnosis.Kind;
import io.github.xiaowuiot.vehicle.ai.assist.diagnosis.Diagnosis.Severity;
import io.github.xiaowuiot.vehicle.core.device.RawMessageLog;
import io.github.xiaowuiot.vehicle.core.geo.GeoMath;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.platform.track.TrackAnalyzer;
import io.github.xiaowuiot.vehicle.platform.track.TrackPoint;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 接入诊断规则（纯函数）：根据会话、原始报文、上下线记录、注册申请、影子和轨迹给出确定的结论。
 * 结论由规则得出，模型只负责把结论写成人话，不参与判断。
 */
public final class DiagnosisRules {

    /** 一小时内上下线超过这个次数算频繁掉线。 */
    static final int FLAPPING_THRESHOLD = 6;
    /** 定位时间和收到时间差超过这个值算终端时钟不准或积压补传。 */
    static final Duration CLOCK_SKEW = Duration.ofMinutes(10);
    /** 漂移点占比超过这个值算严重。 */
    static final double SEVERE_DRIFT_RATIO = 0.1;

    
    

    private DiagnosisRules() {
    }

    public static Diagnosis diagnose(AccessFacts f, Kind kind, double driftSpeedKmh) {
        Map<String, Finding> out = new LinkedHashMap<>();
        archive(f, out);
        Exchange ex = Exchange.of(f.raw());
        switch (kind) {
            case OFFLINE -> offline(f, ex, out);
            case AUTH -> auth(f, ex, out);
            case DRIFT -> drift(f, driftSpeedKmh, out);
            case AUTO -> {
                offline(f, ex, out);
                auth(f, ex, out);
                drift(f, driftSpeedKmh, out);
            }
        }
        List<Finding> findings = out.values().stream()
                .sorted(Comparator.comparing((Finding x) -> x.severity().ordinal()).reversed()).toList();
        String conclusion = findings.stream().filter(x -> x.severity() != Severity.INFO).findFirst()
                .map(Finding::title).orElse(findings.isEmpty() ? Messages.get("ai.diag.noIssue") : findings.getFirst().title());
        return new Diagnosis(kind, findings, conclusion);
    }

    // ---------------- 档案 ----------------

    private static void archive(AccessFacts f, Map<String, Finding> out) {
        if (f.device() == null || !f.device().registered()) {
            AccessFacts.PendingFacts p = f.pending();
            if (p != null && "PENDING".equals(p.status())) {
                put(out, "UNREGISTERED_PENDING", Severity.ERROR, t("UNREGISTERED_PENDING", "title"),
                        t("UNREGISTERED_PENDING", "evidence", p.attempts(), p.lastAttemptAt()),
                        t("UNREGISTERED_PENDING", "suggestion"));
            } else if (p != null && "REJECTED".equals(p.status())) {
                put(out, "UNREGISTERED_REJECTED", Severity.ERROR, t("UNREGISTERED_REJECTED", "title"),
                        t("UNREGISTERED_REJECTED", "evidence"), t("UNREGISTERED_REJECTED", "suggestion"));
            } else if ("REJECT".equals(f.registrationPolicy())) {
                put(out, "UNREGISTERED_POLICY", Severity.ERROR, t("UNREGISTERED_POLICY", "title"),
                        t("UNREGISTERED_POLICY", "evidence"), t("UNREGISTERED_POLICY", "suggestion"));
            } else {
                put(out, "UNREGISTERED", Severity.WARN, t("UNREGISTERED", "title"), t("UNREGISTERED", "evidence"),
                        t("UNREGISTERED", "suggestion"));
            }
        }
        if ("DISABLED".equals(f.terminalStatus()) || "RETIRED".equals(f.terminalStatus())) {
            put(out, "TERMINAL_DISABLED", Severity.ERROR, t("TERMINAL_DISABLED", "title", Messages.get("ai.diag.status." + f.terminalStatus())),
                    t("TERMINAL_DISABLED", "evidence", f.terminalStatus()), t("TERMINAL_DISABLED", "suggestion"));
        }
    }

    // ---------------- 不在线 ----------------

    private static void offline(AccessFacts f, Exchange ex, Map<String, Finding> out) {
        if (f.session() != null) {
            put(out, "ONLINE", Severity.INFO, t("ONLINE", "title"),
                    t("ONLINE", "evidence", f.session().connectedAt(), f.session().remoteAddress(),
                            f.session().lastActiveAt()), null);
            return;
        }
        if (f.raw().isEmpty()) {
            put(out, "NO_TRAFFIC", Severity.ERROR, t("NO_TRAFFIC", "title"),
                    t("NO_TRAFFIC", "evidence"),
                    t("NO_TRAFFIC", "suggestion"));
        } else {
            ex.lastUp().ifPresent(m -> put(out, "LAST_UPLINK", Severity.INFO, t("LAST_UPLINK", "title", m.time()),
                    t("LAST_UPLINK", "evidence", m.messageId(), human(Duration.between(m.time(), f.now()))), null));
            if (ex.heartbeats() == 0 && ex.locations() == 0 && ex.uplinks() > 0) {
                put(out, "NO_SESSION_TRAFFIC", Severity.WARN, t("NO_SESSION_TRAFFIC", "title"),
                        t("NO_SESSION_TRAFFIC", "evidence"), t("NO_SESSION_TRAFFIC", "suggestion"));
            }
        }
        if (f.shadow() != null && f.shadow().activeAt() != null) {
            put(out, "LAST_ACTIVE", Severity.INFO, t("LAST_ACTIVE", "title", f.shadow().activeAt()),
                    t("LAST_ACTIVE", "evidence", human(Duration.between(f.shadow().activeAt(), f.now()))), null);
        }
        Optional<AccessFacts.OnlineEvent> lastOffline = f.onlineLogs().stream().filter(e -> !e.online()).findFirst();
        lastOffline.ifPresent(e -> {
            String reason = e.reason() == null ? Messages.get("ai.diag.unknown") : e.reason();
            boolean replaced = reason.contains("顶替") || reason.contains("新连接") || reason.toLowerCase().contains("replaced");
            put(out, replaced ? "SESSION_REPLACED" : "LAST_OFFLINE", replaced ? Severity.WARN : Severity.INFO,
                    replaced ? t("SESSION_REPLACED", "title") : t("LAST_OFFLINE", "title", reason), Messages.get("ai.diag.offlineAt").formatted(e.at()),
                    replaced ? t("SESSION_REPLACED", "suggestion") : suggestionFor(reason));
        });
        long toggles = f.onlineLogs().stream().filter(e -> e.at() != null && e.at().isAfter(f.now().minus(Duration.ofHours(1))))
                .count();
        if (toggles >= FLAPPING_THRESHOLD) {
            put(out, "FLAPPING", Severity.WARN, t("FLAPPING", "title"), t("FLAPPING", "evidence", toggles),
                    t("FLAPPING", "suggestion"));
        }
    }

    private static String suggestionFor(String reason) {
        if (reason.contains("心跳") || reason.contains("超时") || reason.toLowerCase().contains("heartbeat") || reason.toLowerCase().contains("timeout")) {
            return Messages.get("ai.diag.heartbeatTimeout");
        }
        return null;
    }

    // ---------------- 鉴权 ----------------

    private static void auth(AccessFacts f, Exchange ex, Map<String, Finding> out) {
        ex.lastAuthReply().ifPresent(r -> {
            if (r.result() == 0) {
                put(out, "AUTH_OK", Severity.INFO, t("AUTH_OK", "title"), t("AUTH_OK", "evidence"), null);
            } else {
                put(out, "AUTH_REJECTED", Severity.ERROR, t("AUTH_REJECTED", "title", text("replyResult", 4, r.result())),
                        t("AUTH_REJECTED", "evidence", r.result()),
                        t("AUTH_REJECTED", "suggestion"));
            }
        });
        ex.lastRegisterResult().ifPresent(result -> {
            if (result != 0) {
                put(out, "REGISTER_REJECTED", Severity.ERROR, t("REGISTER_REJECTED", "title", text("registerResult", 5, result)),
                        t("REGISTER_REJECTED", "evidence", result),
                        result == 1 || result == 3 ? t("REGISTER_REJECTED", "bound")
                                : t("REGISTER_REJECTED", "missing"));
            }
        });
        if (ex.registers() >= 3 && ex.auths() == 0) {
            put(out, "REGISTER_LOOP", Severity.WARN, t("REGISTER_LOOP", "title"),
                    t("REGISTER_LOOP", "evidence", ex.registers()),
                    t("REGISTER_LOOP", "suggestion"));
        }
        if (ex.auths() >= 3 && ex.lastAuthReply().isEmpty()) {
            put(out, "AUTH_NO_REPLY", Severity.WARN, t("AUTH_NO_REPLY", "title"),
                    t("AUTH_NO_REPLY", "evidence", ex.auths()),
                    t("AUTH_NO_REPLY", "suggestion"));
        }
        if (ex.problems() > 0) {
            put(out, "FRAME_PROBLEMS", Severity.WARN, t("FRAME_PROBLEMS", "title", ex.problems()),
                    t("FRAME_PROBLEMS", "evidence", ex.sampleProblem()),
                    t("FRAME_PROBLEMS", "suggestion"));
        }
    }

    // ---------------- 漂移 ----------------

    private static void drift(AccessFacts f, double driftSpeedKmh, Map<String, Finding> out) {
        Position p = f.shadow() == null ? null : f.shadow().position();
        if (p == null) {
            put(out, "NO_POSITION", Severity.WARN, t("NO_POSITION", "title"), t("NO_POSITION", "evidence"), null);
        } else {
            if (!p.located()) {
                put(out, "NOT_LOCATED", Severity.WARN, t("NOT_LOCATED", "title"),
                        t("NOT_LOCATED", "evidence"), t("NOT_LOCATED", "suggestion"));
            }
            if (p.satellites() != null && p.satellites() < 4) {
                put(out, "FEW_SATELLITES", Severity.WARN, t("FEW_SATELLITES", "title", p.satellites()),
                        t("FEW_SATELLITES", "evidence"), t("FEW_SATELLITES", "suggestion"));
            }
        }
        List<TrackPoint> points = f.track();
        if (points.size() < 2) {
            return;
        }
        List<TrackPoint> kept = TrackAnalyzer.filterDrift(points, driftSpeedKmh);
        int drift = points.size() - kept.size();
        long notLocated = points.stream().filter(t -> !t.located() || t.lng() == 0 && t.lat() == 0).count();
        double maxJump = 0;
        for (int i = 1; i < points.size(); i++) {
            TrackPoint a = points.get(i - 1);
            TrackPoint b = points.get(i);
            long s = Math.abs(Duration.between(a.gpsTime(), b.gpsTime()).toSeconds());
            if (s > 0 && a.located() && b.located()) {
                maxJump = Math.max(maxJump, GeoMath.distance(a.point(), b.point()) / s * 3.6);
            }
        }
        if (drift - notLocated > 0) {
            double ratio = (double) (drift - notLocated) / points.size();
            put(out, "DRIFT_POINTS", ratio >= SEVERE_DRIFT_RATIO ? Severity.ERROR : Severity.WARN,
                    t("DRIFT_POINTS", "title", drift - notLocated, ratio * 100),
                    t("DRIFT_POINTS", "evidence", points.size(), maxJump, driftSpeedKmh),
                            
                    t("DRIFT_POINTS", "suggestion"));
        }
        if (notLocated > 0) {
            put(out, "UNLOCATED_POINTS", Severity.INFO, t("UNLOCATED_POINTS", "title", notLocated),
                    Messages.get("ai.diag.points").formatted(points.size()), null);
        }
        long skewed = points.stream().filter(t -> !t.replay() && t.receivedAt() != null
                && Duration.between(t.gpsTime(), t.receivedAt()).abs().compareTo(CLOCK_SKEW) > 0).count();
        if (skewed > 0) {
            put(out, "CLOCK_SKEW", Severity.WARN, t("CLOCK_SKEW", "title", skewed),
                    t("CLOCK_SKEW", "evidence"), t("CLOCK_SKEW", "suggestion"));
        }
        if (drift == 0 && skewed == 0) {
            put(out, "TRACK_OK", Severity.INFO, t("TRACK_OK", "title"), Messages.get("ai.diag.points").formatted(points.size()), null);
        }
    }

    // ---------------- 工具 ----------------

    private static String t(String code, String part, Object... args) {
        String s = Messages.get("ai.diag." + code + "." + part);
        return args.length == 0 ? s : s.formatted(args);
    }

    private static void put(Map<String, Finding> out, String code, Severity severity, String title, String evidence,
                            String suggestion) {
        out.putIfAbsent(code, new Finding(code, severity, title, evidence, suggestion));
    }

    private static String text(String prefix, int count, int value) {
        return value >= 0 && value < count ? Messages.get("ai.diag." + prefix + "." + value) : Messages.get("ai.diag.resultUnknown").formatted(value);
    }

    static String human(Duration d) {
        long s = Math.max(0, d.toSeconds());
        if (s < 120) {
            return Messages.get("ai.diag.unit.sec").formatted(s);
        }
        if (s < 7200) {
            return Messages.get("ai.diag.unit.min").formatted(s / 60);
        }
        if (s < 172_800) {
            return Messages.get("ai.diag.unit.hour").formatted(s / 3600);
        }
        return Messages.get("ai.diag.unit.day").formatted(s / 86_400);
    }

    /**
     * 原始报文里和接入相关的统计。
     */
    record Exchange(int uplinks, int registers, int auths, int heartbeats, int locations, int problems,
                    String sampleProblem, Optional<RawMessageLog.RawMessage> lastUp,
                    Optional<Jt808Peek.GeneralReply> lastAuthReply, Optional<Integer> lastRegisterResult) {

        static Exchange of(List<RawMessageLog.RawMessage> newestFirst) {
            List<RawMessageLog.RawMessage> list = new ArrayList<>(newestFirst);
            list.sort(Comparator.comparing(RawMessageLog.RawMessage::time, Comparator.nullsFirst(Comparator.naturalOrder())));
            int up = 0, reg = 0, auth = 0, hb = 0, loc = 0, problems = 0;
            String sample = null;
            RawMessageLog.RawMessage lastUp = null;
            Jt808Peek.GeneralReply authReply = null;
            Integer registerResult = null;
            for (RawMessageLog.RawMessage m : list) {
                if (m.problem() != null && !m.problem().isBlank()) {
                    problems++;
                    sample = sample == null ? m.problem() : sample;
                }
                if (m.direction() == RawMessageLog.Direction.UP) {
                    up++;
                    lastUp = m;
                    switch (m.messageId()) {
                        case Jt808Peek.TERMINAL_REGISTER -> reg++;
                        case Jt808Peek.TERMINAL_AUTH -> auth++;
                        case 0x0002 -> hb++;
                        case 0x0200, 0x0704 -> loc++;
                        default -> {
                            // 其他上行消息只计数
                        }
                    }
                    continue;
                }
                Optional<Jt808Peek.Frame> frame = Jt808Peek.parse(m.hex());
                if (frame.isEmpty()) {
                    continue;
                }
                Optional<Jt808Peek.GeneralReply> reply = Jt808Peek.generalReply(frame.get());
                if (reply.isPresent() && reply.get().replyMessageId() == Jt808Peek.TERMINAL_AUTH) {
                    authReply = reply.get();
                }
                Optional<Integer> rr = Jt808Peek.registerResult(frame.get());
                if (rr.isPresent()) {
                    registerResult = rr.get();
                }
            }
            return new Exchange(up, reg, auth, hb, loc, problems, sample, Optional.ofNullable(lastUp),
                    Optional.ofNullable(authReply), Optional.ofNullable(registerResult));
        }
    }
}

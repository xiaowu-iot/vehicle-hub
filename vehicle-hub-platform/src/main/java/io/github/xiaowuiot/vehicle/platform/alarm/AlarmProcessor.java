package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.Ids;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.core.model.SafetyAlarm;
import io.github.xiaowuiot.vehicle.platform.alarm.AlarmCatalog.AlarmType;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.LongFunction;
import java.util.function.Predicate;

/**
 * 报警引擎的核心：每台终端一个 {@link VehicleAlarmState}，输入事件，输出「产生 / 更新 / 结束」三种动作。
 * <ul>
 *   <li>终端报警位：上升沿产生、下降沿结束</li>
 *   <li>平台规则：每个定位点投票，投了 Raise 的产生或更新，开着但没人投票的结束（见 {@link Vote}）</li>
 *   <li>主动安全：标志状态 1 开始 / 2 结束；0（没有开始结束之分）当作瞬时报警</li>
 *   <li>新能源：每帧实时数据里的通用报警标志位，和终端报警位一样按位比较</li>
 *   <li>离线超时、主动安全自动结束：由外部定时调用 {@link #checkOffline}、{@link #closeStale}</li>
 * </ul>
 * 不碰 IO：落库和发事件交给 {@link Sink}，ID 在这里直接生成，事件可以立刻发出去，不用等库写完。
 */
public final class AlarmProcessor {

    /** 引擎的输出。在持有车辆状态锁的线程里调用，实现方只能做非阻塞的事（入队、发布事件）。 */
    public interface Sink {
        void raised(OpenAlarm alarm);

        /** 持续中的报警有进展（已按 progressInterval 节流）。 */
        void progressed(OpenAlarm alarm);

        void closed(OpenAlarm alarm);
    }

    public record Settings(double overspeedHysteresis, Duration progressInterval, Duration safetyAutoClose) {
        public static final Settings DEFAULT = new Settings(3, Duration.ofSeconds(30), Duration.ofMinutes(10));
    }

    private final Function<DeviceRef, VehicleRules> rules;
    private final LongFunction<Integer> speedLimits;
    private final Predicate<DeviceRef> evaluatesRules;
    private final Sink sink;
    private final Settings settings;
    private final RuleEvaluator evaluator;
    private final ZoneId zone;
    private final Map<String, VehicleAlarmState> states = new ConcurrentHashMap<>();

    /** 定位时间最多比平台收到的时间超前多少（终端和平台的时钟误差、时区填错的容忍度）。 */
    static final Duration MAX_CLOCK_AHEAD = Duration.ofMinutes(10);

    /**
     * @param rules          车辆生效的规则
     * @param speedLimits    车辆自己的限速，没有返回空
     * @param evaluatesRules 这台终端是否参与平台规则判断（一车多终端时只用主终端判断，避免重复报警）
     */
    public AlarmProcessor(Function<DeviceRef, VehicleRules> rules, LongFunction<Integer> speedLimits,
                          Predicate<DeviceRef> evaluatesRules, Sink sink, Settings settings, ZoneId zone) {
        this.rules = rules;
        this.speedLimits = speedLimits;
        this.evaluatesRules = evaluatesRules;
        this.sink = sink;
        this.settings = settings;
        this.zone = zone;
        this.evaluator = new RuleEvaluator(settings.overspeedHysteresis(), zone);
    }

    // ======================= 事件 =======================

    /** 实时位置（补传点不要传进来）。 */
    public void onLocation(DeviceRef ref, Position p, Instant receivedAt) {
        Instant t = p.gpsTime() != null ? p.gpsTime() : receivedAt;
        if (t.isAfter(receivedAt.plus(MAX_CLOCK_AHEAD))) {
            // 终端时钟错乱报来「未来」的点改用接收时间：一旦把未来时间记成 lastAt，之后正常的点都会被当成乱序旧点丢掉，
            // 这台车的报警判断就停了
            t = receivedAt;
        }
        VehicleAlarmState s = state(ref);
        s.lock.lock();
        try {
            s.device = ref;
            // 乱序的旧点不参与判断，否则持续时间会倒退、上升沿会错判
            if (s.lastAt != null && t.isBefore(s.lastAt)) {
                return;
            }
            s.lastPosition = p;
            s.lastAt = t;
            closeIfOpen(s, AlarmKeys.OFFLINE, t, p);
            terminalBits(s, p, t);
            if (p.located() && evaluatesRules.test(ref)) {
                VehicleRules vr = rules.apply(ref);
                Map<String, Vote> votes;
                if (vr.isEmpty()) {
                    s.memory.clear();
                    votes = Map.of();
                } else {
                    Integer limit = ref.vehicleId() == null ? null : speedLimits.apply(ref.vehicleId());
                    votes = evaluator.evaluate(vr, s, p, t, limit);
                }
                reconcile(s, AlarmKeys::isPlatform, votes, p, t);
            }
        } finally {
            s.lock.unlock();
        }
    }

    public void onSafetyAlarm(DeviceRef ref, SafetyAlarm alarm, Position position, Instant receivedAt) {
        AlarmType type = AlarmCatalog.safety(alarm.category(), alarm.typeCode());
        int level = alarm.level() > 0 ? AlarmCatalog.safetyLevel(alarm.level()) : type.level();
        String key = AlarmKeys.safety(alarm.category(), alarm.typeCode());
        Instant t = alarm.occurredAt() != null ? alarm.occurredAt() : receivedAt;
        String detail = safetyDetail(alarm);
        VehicleAlarmState s = state(ref);
        s.lock.lock();
        try {
            s.device = ref;
            Position p = position != null ? position : s.lastPosition;
            OpenAlarm open = s.open.get(key);
            switch (alarm.status()) {
                case 1 -> {
                    if (open != null) {
                        progress(open, p, t, null, level);
                    } else {
                        raise(s, key, type, level, p, t, detail, null, null, alarm.alarmKey());
                    }
                }
                case 2 -> {
                    if (open != null) {
                        close(s, key, t, p);
                    } else {
                        instant(s, key, type, level, p, t, detail, alarm.alarmKey());
                    }
                }
                default -> {
                    if (open != null) {
                        progress(open, p, t, null, level);
                    } else {
                        instant(s, key, type, level, p, t, detail, alarm.alarmKey());
                    }
                }
            }
        } finally {
            s.lock.unlock();
        }
    }

    /**
     * 新能源 / 排放数据：32960 的 {@code alarm.flags}（通用报警标志）和 {@code alarm.level}（最高报警等级），
     * HJ 1239 的 {@code obd.mil}（故障灯）。没带这些字段的帧（登入、登出）不影响已有报警。
     */
    public void onEnergy(DeviceRef ref, Map<String, Object> data, Instant at) {
        VehicleAlarmState s = state(ref);
        s.lock.lock();
        try {
            s.device = ref;
            Position p = s.lastPosition;
            if (data.get("alarm") instanceof Map<?, ?> alarm && alarm.get("flags") instanceof Number flagsValue) {
                long flags = flagsValue.longValue() & 0xFFFF_FFFFL;
                int level = AlarmCatalog.energyLevel(alarm.get("level") instanceof Number n ? n.intValue() : 1);
                for (String key : List.copyOf(s.open.keySet())) {
                    if (AlarmKeys.isEnergyBit(key) && (flags & (1L << AlarmKeys.bitOf(key))) == 0) {
                        close(s, key, at, p);
                    }
                }
                for (long rest = flags; rest != 0; rest &= rest - 1) {
                    int bit = Long.numberOfTrailingZeros(rest);
                    holdOrRaise(s, AlarmKeys.energy(bit), AlarmCatalog.energyBit(bit), level, p, at, null);
                }
            }
            if (data.get("obd") instanceof Map<?, ?> obd && obd.get("mil") != null) {
                boolean on = switch (obd.get("mil")) {
                    case Number n -> n.intValue() == 1;
                    case Boolean b -> b;
                    default -> false;
                };
                if (on) {
                    holdOrRaise(s, AlarmKeys.ENERGY_MIL, AlarmCatalog.ENERGY_MIL, AlarmCatalog.ENERGY_MIL.level(), p, at,
                            null);
                } else {
                    closeIfOpen(s, AlarmKeys.ENERGY_MIL, at, p);
                }
            }
        } finally {
            s.lock.unlock();
        }
    }

    /** 下线：平台看不到之后发生的事，开着的报警统一结束；规则记忆保留（疲劳驾驶重连后接着算）。 */
    public void onOffline(DeviceRef ref, Instant at) {
        VehicleAlarmState s = states.get(ref.terminalId());
        if (s == null) {
            return;
        }
        s.lock.lock();
        try {
            for (String key : List.copyOf(s.open.keySet())) {
                close(s, key, at, s.lastPosition);
            }
        } finally {
            s.lock.unlock();
        }
    }

    /**
     * 已经离线的终端还挂着离线超时以外的报警：只会出现在重启恢复之后（停机期间终端掉线，收不到下线事件）。
     * 平台看不到离线之后的情况，按 {@link #onOffline} 的口径结束，结束时间取最后一次看到它的时间；
     * 不然这些报警永远「进行中」。离线之后才有动静的报警（重连瞬间的竞争）不动。
     */
    public void closeWhileOffline(DeviceRef ref, Instant offlineSince) {
        VehicleAlarmState s = states.get(ref.terminalId());
        if (s == null || s.open.isEmpty()) {
            return;
        }
        s.lock.lock();
        try {
            for (OpenAlarm a : List.copyOf(s.open.values())) {
                if (!AlarmKeys.OFFLINE.equals(a.getKey()) && !a.getLastAt().isAfter(offlineSince)) {
                    close(s, a.getKey(), a.getLastAt(), null);
                }
            }
        } finally {
            s.lock.unlock();
        }
    }

    public void onOnline(DeviceRef ref, Instant at) {
        VehicleAlarmState s = states.get(ref.terminalId());
        if (s == null) {
            return;
        }
        s.lock.lock();
        try {
            s.device = ref;
            closeIfOpen(s, AlarmKeys.OFFLINE, at, s.lastPosition);
        } finally {
            s.lock.unlock();
        }
    }

    // ======================= 定时检查 =======================

    /**
     * 离线超时：离线时长超过生效规则里的阈值就报警（取阈值最小的那条规则）。
     *
     * @param offlineSince 下线时间
     * @param lastPosition 最后位置（来自设备影子），可空
     */
    public void checkOffline(DeviceRef ref, Instant offlineSince, Position lastPosition, Instant now) {
        if (!evaluatesRules.test(ref)) {
            return;
        }
        Optional<CompiledRule> rule = rules.apply(ref).bindings().stream().map(VehicleRules.Binding::rule)
                .filter(r -> r.params() instanceof RuleParams.OfflineTimeout)
                .filter(r -> r.schedule().active(now, zone))
                .min((a, b) -> Integer.compare(timeout(a), timeout(b)));
        if (rule.isEmpty()) {
            return;
        }
        CompiledRule r = rule.get();
        Instant startAt = offlineSince.plus(Duration.ofMinutes(timeout(r)));
        if (now.isBefore(startAt)) {
            return;
        }
        VehicleAlarmState s = state(ref);
        s.lock.lock();
        try {
            if (s.isOpen(AlarmKeys.OFFLINE)) {
                return;
            }
            Position p = lastPosition != null ? lastPosition : s.lastPosition;
            AlarmType type = AlarmCatalog.PLATFORM_OFFLINE_TIMEOUT;
            raise(s, AlarmKeys.OFFLINE, type, r.levelOr(type.level()), p, startAt,
                    Messages.get("platform.alarm.detail.offline", String.valueOf(timeout(r))), r.id(), null, null);
        } finally {
            s.lock.unlock();
        }
    }

    /** 影子显示已在线，但没收到上线事件（事件被丢弃）时兜底结束离线报警。 */
    public void checkOnline(DeviceRef ref, Instant now) {
        onOnline(ref, now);
    }

    /** 只有开始、迟迟等不到结束标志的主动安全报警：最后一次消息之后超过阈值就结束。 */
    public void closeStale(Instant now) {
        Instant deadline = now.minus(settings.safetyAutoClose());
        for (VehicleAlarmState s : states.values()) {
            s.lock.lock();
            try {
                for (OpenAlarm a : List.copyOf(s.open.values())) {
                    if (AlarmKeys.isSafety(a.getKey()) && a.getLastAt().isBefore(deadline)) {
                        close(s, a.getKey(), a.getLastAt(), null);
                    }
                }
            } finally {
                s.lock.unlock();
            }
        }
    }

    // ======================= 恢复与查询 =======================

    /** 启动时把库里未结束的报警装回状态机，重启前后同一报警继续去重。 */
    public void restore(Collection<OpenAlarm> alarms) {
        for (OpenAlarm a : alarms) {
            VehicleAlarmState s = state(a.getDevice());
            s.lock.lock();
            try {
                s.open.put(a.getKey(), a);
            } finally {
                s.lock.unlock();
            }
        }
    }

    public int openCount() {
        return states.values().stream().mapToInt(s -> s.open.size()).sum();
    }

    /** 终端当前未结束的报警（测试、诊断用）。 */
    public List<OpenAlarm> open(String terminalId) {
        VehicleAlarmState s = states.get(terminalId);
        if (s == null) {
            return List.of();
        }
        s.lock.lock();
        try {
            return List.copyOf(s.open.values());
        } finally {
            s.lock.unlock();
        }
    }

    // ======================= 内部 =======================

    private static int timeout(CompiledRule r) {
        return ((RuleParams.OfflineTimeout) r.params()).timeoutMinutes();
    }

    private VehicleAlarmState state(DeviceRef ref) {
        return states.computeIfAbsent(ref.terminalId(), k -> new VehicleAlarmState(ref));
    }

    private void terminalBits(VehicleAlarmState s, Position p, Instant t) {
        long bits = p.alarmFlags() & 0xFFFF_FFFFL;
        for (String key : List.copyOf(s.open.keySet())) {
            if (AlarmKeys.isTerminal(key) && (bits & (1L << AlarmKeys.bitOf(key))) == 0) {
                close(s, key, t, p);
            }
        }
        for (long rest = bits; rest != 0; rest &= rest - 1) {
            int bit = Long.numberOfTrailingZeros(rest);
            AlarmType type = AlarmCatalog.terminalBit(bit);
            holdOrRaise(s, AlarmKeys.terminal(bit), type, type.level(), p, t, TerminalAlarmDetail.of(bit, p));
        }
    }

    private void reconcile(VehicleAlarmState s, Predicate<String> ownKeys, Map<String, Vote> votes, Position p,
                           Instant t) {
        votes.forEach((key, vote) -> {
            OpenAlarm open = s.open.get(key);
            switch (vote) {
                case Vote.Raise r -> {
                    if (open == null) {
                        raise(s, key, r.type(), r.level(), p, t, r.detail(), r.ruleId(), r.fenceId(), null);
                    } else {
                        progress(open, p, t, r.detail(), r.level());
                    }
                }
                case Vote.Hold h -> {
                    if (open != null) {
                        progress(open, p, t, null, 0);
                    }
                }
            }
        });
        List<String> ended = new ArrayList<>();
        for (String key : s.open.keySet()) {
            if (ownKeys.test(key) && !votes.containsKey(key)) {
                ended.add(key);
            }
        }
        ended.forEach(key -> close(s, key, t, p));
    }

    private void holdOrRaise(VehicleAlarmState s, String key, AlarmType type, int level, Position p, Instant t,
                             String detail) {
        OpenAlarm open = s.open.get(key);
        if (open != null) {
            progress(open, p, t, detail, level);
        } else {
            raise(s, key, type, level, p, t, detail, null, null, null);
        }
    }

    private void raise(VehicleAlarmState s, String key, AlarmType type, int level, Position p, Instant t,
                       String detail, Long ruleId, Long fenceId, String alarmKey) {
        OpenAlarm a = new OpenAlarm(Ids.next(), key, type, level, s.device, t, p, detail, ruleId, fenceId, alarmKey);
        s.open.put(key, a);
        sink.raised(a);
    }

    /** 瞬时报警：开始即结束（主动安全的单次事件）。 */
    private void instant(VehicleAlarmState s, String key, AlarmType type, int level, Position p, Instant t,
                         String detail, String alarmKey) {
        OpenAlarm a = new OpenAlarm(Ids.next(), key, type, level, s.device, t, p, detail, null, null, alarmKey);
        sink.raised(a);
        a.close(t, p);
        sink.closed(a);
    }

    private void progress(OpenAlarm a, Position p, Instant t, String detail, int level) {
        a.touch(p, t, detail, level);
        if (Duration.between(a.writtenAt, a.getLastAt()).compareTo(settings.progressInterval()) >= 0) {
            a.writtenAt = a.getLastAt();
            sink.progressed(a);
        }
    }

    private void close(VehicleAlarmState s, String key, Instant t, Position p) {
        OpenAlarm a = s.open.remove(key);
        if (a != null) {
            a.close(t, p);
            sink.closed(a);
        }
    }

    private void closeIfOpen(VehicleAlarmState s, String key, Instant t, Position p) {
        if (s.isOpen(key)) {
            close(s, key, t, p);
        }
    }

    private static String safetyDetail(SafetyAlarm a) {
        StringBuilder sb = new StringBuilder(a.typeName() == null ? a.category().name() : a.typeName());
        if (a.level() > 0) {
            sb.append(Messages.get("platform.alarm.detail.safetyLevel", a.level()));
        }
        if (a.details().get("speed") instanceof Number speed) {
            sb.append(Messages.get("platform.alarm.detail.safetySpeed", String.valueOf(speed)));
        }
        if (a.attachmentCount() > 0) {
            sb.append(Messages.get("platform.alarm.detail.safetyAttachments", a.attachmentCount()));
        }
        return sb.toString();
    }
}

package io.github.xiaowuiot.vehicle.ai.patrol;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.AiGate;
import io.github.xiaowuiot.vehicle.ai.AiProperties;
import io.github.xiaowuiot.vehicle.ai.agent.ConfirmableTool;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolRegistry;
import io.github.xiaowuiot.vehicle.ai.agent.ToolResult;
import io.github.xiaowuiot.vehicle.ai.agent.ToolSource;
import io.github.xiaowuiot.vehicle.ai.agent.action.ActionService;
import io.github.xiaowuiot.vehicle.ai.agent.action.ActionView;
import io.github.xiaowuiot.vehicle.ai.model.CallPurpose;
import io.github.xiaowuiot.vehicle.ai.model.ChatRequest;
import io.github.xiaowuiot.vehicle.ai.model.ChatResponse;
import io.github.xiaowuiot.vehicle.ai.model.ModelGateway;
import io.github.xiaowuiot.vehicle.ai.model.ModelRole;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubProperties;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.SessionRegistry;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809AdminService;
import io.github.xiaowuiot.vehicle.integration.jt809.lower.Jt809LowerService;
import io.github.xiaowuiot.vehicle.integration.push.PushDispatcher;
import io.github.xiaowuiot.vehicle.integration.push.PushTargetService;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.github.xiaowuiot.vehicle.platform.common.Specs;
import io.github.xiaowuiot.vehicle.platform.device.Terminal;
import io.github.xiaowuiot.vehicle.platform.device.TerminalModel;
import io.github.xiaowuiot.vehicle.platform.device.TerminalModelRepository;
import io.github.xiaowuiot.vehicle.platform.device.TerminalRepository;
import io.github.xiaowuiot.vehicle.platform.monitor.MonitorService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.SmartLifecycle;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;

/**
 * 运维值守 Agent：定时巡检在线率、同型号批量掉线、推送目标、809 链路、事件总线丢消息、磁盘空间。
 * <ol>
 *   <li>采集快照，规则判断（{@link PatrolRules}），结论确定、可复核</li>
 *   <li>需要执行的动作（暂停推送目标、重连 809 链路）生成待确认动作，有 agent:manage 的人确认后才执行</li>
 *   <li>有问题且配了模型时，让模型归因、写处置建议；没配模型只输出规则结论</li>
 *   <li>结果存表，并发布 {@link PatrolCompleted} 应用事件，其他组件（通知、前端推送）可以订阅</li>
 * </ol>
 * 巡检以系统身份运行（全平台范围）。
 */
@Slf4j
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
public class PatrolService implements SmartLifecycle {

    private static final String SYSTEM = """
            你是车辆设备平台的运维值守工程师。下面是本次自动巡检用规则发现的问题（JSON）和采集到的指标。
            请：1）判断这些问题之间有没有关联、最可能的根因；2）按优先级给出处置建议（具体到该检查什么、怎么操作）；
            3）已生成待确认动作的，说明确认前要核实什么。
            只依据给出的数据，不要编造数字；不确定的说明需要进一步排查。纯文本，不超过 400 字。
            """;

    private final AiGate gate;
    private final AiProperties props;
    private final HubProperties hub;
    private final EventBus bus;
    private final MonitorService monitor;
    private final ObjectProvider<SessionRegistry> sessions;
    private final TerminalRepository terminals;
    private final TerminalModelRepository terminalModels;
    private final ObjectProvider<PushTargetService> pushTargets;
    private final ObjectProvider<Jt809AdminService> jt809;
    private final ToolRegistry registry;
    private final ActionService actions;
    private final ModelGateway gateway;
    private final PatrolReportRepository reports;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher publisher;
    private final JsonMapper json;
    private final Clock clock;

    private final ReentrantLock running = new ReentrantLock();
    /** 掉线的终端 → 掉线时间；重新上线时移除 */
    private final Map<String, Instant> offline = new ConcurrentHashMap<>();
    private final AtomicReference<PatrolRules.OnlineSnapshot> lastOnline = new AtomicReference<>();
    private final Map<String, EventBus.Stats> lastBus = new ConcurrentHashMap<>();
    private final Map<Long, Long> lastDeadLetters = new ConcurrentHashMap<>();
    private volatile Instant lastRunAt;
    private volatile EventBus.Subscription subscription;

    public PatrolService(AiGate gate, AiProperties props, HubProperties hub, EventBus bus, MonitorService monitor,
                         ObjectProvider<SessionRegistry> sessions, TerminalRepository terminals,
                         TerminalModelRepository terminalModels, ObjectProvider<PushTargetService> pushTargets,
                         ObjectProvider<Jt809AdminService> jt809, ToolRegistry registry, ActionService actions,
                         ModelGateway gateway, PatrolReportRepository reports, TransactionTemplate tx,
                         ApplicationEventPublisher publisher, JsonMapper json, Clock clock) {
        this.gate = gate;
        this.props = props;
        this.hub = hub;
        this.bus = bus;
        this.monitor = monitor;
        this.sessions = sessions;
        this.terminals = terminals;
        this.terminalModels = terminalModels;
        this.pushTargets = pushTargets;
        this.jt809 = jt809;
        this.registry = registry;
        this.actions = actions;
        this.gateway = gateway;
        this.reports = reports;
        this.tx = tx;
        this.publisher = publisher;
        this.json = json;
        this.clock = clock;
    }

    /**
     * @param severity OK / INFO / WARN / CRITICAL
     */
    public record PatrolView(long id, Instant startedAt, Instant finishedAt, String severity, int findingCount,
                             JsonNode findings, JsonNode metrics, String analysis, String model, List<Long> actionIds) {
    }

    /** 巡检完成的应用事件。 */
    public record PatrolCompleted(PatrolView report) {
    }

    // ======================= 调度 =======================

    @Scheduled(fixedDelayString = "${vh.ai.patrol.interval:PT10M}", initialDelayString = "${vh.ai.patrol.interval:PT10M}")
    public void scheduled() {
        if (gate.enabled() && props.getPatrol().isEnabled()) {
            try {
                run();
            } catch (RuntimeException e) {
                log.warn("运维巡检出错", e);
            }
        }
    }

    /**
     * 手动触发：放到一个不带用户身份的虚拟线程里跑，保证按系统范围（全平台）统计，和定时巡检一致。
     */
    public PatrolView runNow() {
        gate.requireEnabled();
        AtomicReference<Object> result = new AtomicReference<>();
        Thread t = Thread.ofVirtual().name("vh-ai-patrol-manual").start(() -> {
            try {
                result.set(run());
            } catch (RuntimeException e) {
                result.set(e);
            }
        });
        try {
            t.join(Duration.ofMinutes(5));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return switch (result.get()) {
            case PatrolView v -> v;
            case RuntimeException e -> throw e;
            case null, default -> throw BizException.i18n(CommonError.CONFLICT, "ai.patrol.running");
        };
    }

    PatrolView run() {
        if (!running.tryLock()) {
            return null;
        }
        try {
            Instant started = clock.instant();
            PatrolRules.Input input = collect(started);
            List<PatrolRules.Finding> findings = PatrolRules.evaluate(input, props.getPatrol());
            List<Long> actionIds = propose(findings);
            String analysis = null;
            String model = null;
            boolean serious = findings.stream().anyMatch(f -> f.severity() != PatrolRules.Severity.INFO);
            if (serious && gateway.available(ModelRole.CHAT)) {
                try {
                    ChatResponse resp = gateway.call(ChatRequest.simple(CallPurpose.PATROL, SYSTEM, "问题：" + json.writeValueAsString(findings)
                            + "\n指标：" + json.writeValueAsString(metrics(input)) + "\n已生成的待确认动作：" + actionIds, false), null);
                    analysis = resp.text().strip();
                    model = resp.model();
                } catch (BizException e) {
                    log.warn("巡检归因调用模型失败：{}", e.getMessage());
                }
            }
            PatrolReport report = save(started, input, findings, actionIds, analysis, model);
            remember(input);
            lastRunAt = started;
            PatrolView view = view(report);
            publisher.publishEvent(new PatrolCompleted(view));
            if (serious) {
                log.warn("运维巡检发现 {} 个问题：{}", findings.size(),
                        findings.stream().map(PatrolRules.Finding::title).collect(Collectors.joining("；")));
            }
            return view;
        } finally {
            running.unlock();
        }
    }

    // ======================= 采集 =======================

    PatrolRules.Input collect(Instant now) {
        MonitorService.Summary s = monitor.summary(null);
        PatrolRules.OnlineSnapshot online = new PatrolRules.OnlineSnapshot(s.total(), s.online(), now);
        return new PatrolRules.Input(now, online, lastOnline.get(), modelOffline(now), pushStates(), linkStates(),
                busStates(), disk());
    }

    private List<PatrolRules.ModelOffline> modelOffline(Instant now) {
        Instant since = lastRunAt == null ? now.minus(props.getPatrol().getInterval()) : lastRunAt;
        SessionRegistry registry = sessions.getIfAvailable();
        List<String> still = offline.entrySet().stream()
                .filter(e -> !e.getValue().isBefore(since))
                .map(Map.Entry::getKey)
                .filter(id -> registry == null || !registry.isOnline(id))
                .toList();
        if (still.size() < props.getPatrol().getBatchOfflineMin()) {
            return List.of();
        }
        Map<Long, Long> byModel = terminals.findByTerminalIdIn(still).stream().filter(t -> t.getModelId() != null)
                .collect(Collectors.groupingBy(Terminal::getModelId, Collectors.counting()));
        Map<Long, String> names = terminalModels.findAllById(byModel.keySet()).stream()
                .collect(Collectors.toMap(TerminalModel::getId, m -> m.getMaker() + " " + m.getModel()));
        return byModel.entrySet().stream().map(e -> new PatrolRules.ModelOffline(e.getKey(),
                names.getOrDefault(e.getKey(), Messages.get("ai.patrol.modelName", String.valueOf(e.getKey()))), e.getValue().intValue(),
                terminals.count(Specs.<Terminal>eq("modelId", e.getKey())))).toList();
    }

    private List<PatrolRules.PushTargetState> pushStates() {
        PushTargetService service = pushTargets.getIfAvailable();
        if (service == null) {
            return List.of();
        }
        return service.list().stream().map(t -> {
            PushDispatcher.Runtime rt = t.runtime();
            return new PatrolRules.PushTargetState(t.id(), t.name(), t.enabled(),
                    rt == null || rt.breaker() == null ? null : rt.breaker().name(), rt == null ? 0 : rt.consecutiveFailures(),
                    rt == null ? 0 : rt.deadLetters(), lastDeadLetters.getOrDefault(t.id(), -1L),
                    rt == null ? null : rt.lastError());
        }).toList();
    }

    private List<PatrolRules.LinkState> linkStates() {
        Jt809AdminService service = jt809.getIfAvailable();
        if (service == null) {
            return List.of();
        }
        return service.links().stream().map(l -> {
            Jt809LowerService.LinkRuntime rt = l.runtime();
            return new PatrolRules.LinkState(l.id(), l.name(), l.enabled(), rt != null && rt.running(),
                    rt != null && rt.link() != null && rt.link().loggedIn(),
                    rt == null || rt.link() == null ? null : rt.link().lastError(), rt == null ? null : rt.startError());
        }).toList();
    }

    private List<PatrolRules.BusState> busStates() {
        List<PatrolRules.BusState> out = new ArrayList<>();
        for (EventBus.Stats s : bus.stats()) {
            EventBus.Stats prev = lastBus.get(s.name());
            if (prev == null) {
                continue;
            }
            out.add(new PatrolRules.BusState(s.name(), Math.max(0, s.dropped() - prev.dropped()),
                    Math.max(0, s.failed() - prev.failed()), s.queued()));
        }
        return out;
    }

    private PatrolRules.DiskState disk() {
        Path dir = hub.getDataDir().toAbsolutePath();
        while (dir != null && !Files.exists(dir)) {
            dir = dir.getParent();
        }
        if (dir == null) {
            return null;
        }
        try {
            FileStore store = Files.getFileStore(dir);
            return new PatrolRules.DiskState(dir.toString(), store.getUsableSpace(), store.getTotalSpace());
        } catch (IOException e) {
            return null;
        }
    }

    private void remember(PatrolRules.Input input) {
        lastOnline.set(input.online());
        bus.stats().forEach(s -> lastBus.put(s.name(), s));
        input.pushTargets().forEach(t -> lastDeadLetters.put(t.id(), t.deadLetters()));
        Instant cutoff = input.now().minus(props.getPatrol().getInterval().multipliedBy(3));
        offline.values().removeIf(at -> at.isBefore(cutoff));
    }

    // ======================= 动作与存储 =======================

    private List<Long> propose(List<PatrolRules.Finding> findings) {
        List<Long> ids = new ArrayList<>();
        ToolContext ctx = ToolContext.system(ToolSource.PATROL);
        for (PatrolRules.Finding f : findings) {
            for (PatrolRules.Suggestion s : f.suggestions()) {
                Optional<ActionView> open = actions.openByRef(s.refKey());
                if (open.isPresent()) {
                    ids.add(open.get().id());
                    continue;
                }
                Optional<ConfirmableTool> tool = registry.find(s.tool()).filter(ConfirmableTool.class::isInstance)
                        .map(ConfirmableTool.class::cast).filter(ConfirmableTool::available);
                if (tool.isEmpty()) {
                    continue;
                }
                try {
                    if (tool.get().invoke(s.args(), ctx) instanceof ToolResult.Proposal p) {
                        ids.add(actions.create(tool.get(), p, ctx, s.refKey()).id());
                    }
                } catch (BizException e) {
                    log.warn("巡检生成动作「{}」失败：{}", s.title(), e.getMessage());
                }
            }
        }
        return ids;
    }

    private Map<String, Object> metrics(PatrolRules.Input in) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("online", in.online());
        m.put("disk", in.disk());
        m.put("pushTargets", in.pushTargets().size());
        m.put("jt809Links", in.links().size());
        m.put("bus", in.bus());
        return m;
    }

    private PatrolReport save(Instant started, PatrolRules.Input input, List<PatrolRules.Finding> findings, List<Long> actionIds,
                              String analysis, String model) {
        PatrolReport r = new PatrolReport();
        r.setStartedAt(started);
        r.setFinishedAt(clock.instant());
        r.setSeverity(findings.stream().map(PatrolRules.Finding::severity).max(Enum::compareTo).map(Enum::name).orElse("OK"));
        r.setFindingCount(findings.size());
        r.setFindings(json.writeValueAsString(findings));
        r.setMetrics(json.writeValueAsString(metrics(input)));
        r.setAnalysis(analysis);
        r.setModel(model);
        r.setActionIds(actionIds.isEmpty() ? null : actionIds.stream().map(String::valueOf).collect(Collectors.joining(",")));
        return tx.execute(s -> reports.save(r));
    }

    public PageResult<PatrolView> page(boolean onlyProblems, PageQuery page) {
        var p = onlyProblems ? reports.findBySeverityInOrderByStartedAtDesc(List.of("WARN", "CRITICAL"), page.pageable())
                : reports.findAllByOrderByStartedAtDesc(page.pageable());
        return PageQuery.result(p, this::view);
    }

    public PatrolView get(long id) {
        return view(reports.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("ai.patrol.record"))));
    }

    @Scheduled(cron = "0 40 3 * * *")
    public void purge() {
        Instant before = clock.instant().minus(Duration.ofDays(Math.max(1, props.getLogRetentionDays())));
        Integer n = tx.execute(s -> reports.deleteBefore(before));
        if (n != null && n > 0) {
            log.info("清理巡检记录 {} 条", n);
        }
    }

    private PatrolView view(PatrolReport r) {
        List<Long> ids = r.getActionIds() == null ? List.of()
                : Arrays.stream(r.getActionIds().split(",")).filter(x -> !x.isBlank()).map(Long::valueOf).toList();
        return new PatrolView(r.getId(), r.getStartedAt(), r.getFinishedAt(), r.getSeverity(), r.getFindingCount(),
                json.readTree(r.getFindings()), r.getMetrics() == null ? null : json.readTree(r.getMetrics()),
                r.getAnalysis(), r.getModel(), ids);
    }

    // ======================= 掉线跟踪 =======================

    void onEvent(HubEvent event) {
        switch (event) {
            case HubEvent.DeviceDisconnected d -> offline.put(d.device().terminalId(), Objects.requireNonNullElse(d.occurredAt(),
                    clock.instant()));
            case HubEvent.DeviceConnected c -> offline.remove(c.device().terminalId());
            default -> {
                // 只订阅了上下线
            }
        }
    }

    @Override
    public void start() {
        if (gate.enabled() && props.getPatrol().isEnabled()) {
            subscription = bus.subscribe(EventBus.Spec.of("ai-patrol", EventType.DEVICE_ONLINE, EventType.DEVICE_OFFLINE)
                    .capacity(20_000).overflow(EventBus.Overflow.DROP_OLDEST), this::onEvent);
        }
    }

    @Override
    public void stop() {
        EventBus.Subscription s = subscription;
        subscription = null;
        if (s != null) {
            s.close();
        }
    }

    @Override
    public boolean isRunning() {
        return subscription != null;
    }
}

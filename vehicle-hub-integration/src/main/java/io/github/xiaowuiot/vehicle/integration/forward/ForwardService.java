package io.github.xiaowuiot.vehicle.integration.forward;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.protocol.jt808.Jt808Version;
import io.github.xiaowuiot.protocol.jt808.MessageId;
import io.github.xiaowuiot.vehicle.core.command.CommandGateway;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.device.DeviceSession;
import io.github.xiaowuiot.vehicle.core.device.Protocol;
import io.github.xiaowuiot.vehicle.core.device.SessionRegistry;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.integration.IntegrationProperties;
import io.github.xiaowuiot.vehicle.integration.support.ConfigChanged;
import io.github.xiaowuiot.vehicle.integration.support.IntegrationTasks;
import io.github.xiaowuiot.vehicle.integration.support.NettyResources;
import io.github.xiaowuiot.vehicle.integration.support.OutboundGuard;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 808 转发（一车多平台）的运行时。
 * <p>
 * 只有存在启用的转发目标时才订阅总线上的原始报文——订阅了 {@code RAW_FRAME}，接入层就要为每一帧额外拷贝一次。
 * 原始帧、上下线事件在同一个订阅里，同一终端落在同一分区，顺序有保证（不会先处理下线再处理它之前的报文）。
 */
@Slf4j
@Component
@ConditionalOnHubRole(HubRole.INTEGRATION)
@ConditionalOnProperty(prefix = "vh.integration.forward", name = "enabled", matchIfMissing = true)
public class ForwardService implements SmartLifecycle {

    private final EventBus bus;
    private final ForwardTargetRepository targets;
    private final TerminalProfiles profiles;
    private final ObjectProvider<SessionRegistry> sessions;
    private final DeviceDirectory directory;
    private final IntegrationTasks tasks;
    private final ForwardSpec.Context context;
    private final Map<Long, ForwardRuntime> runtimes = new ConcurrentHashMap<>();
    private final ReentrantLock lock = new ReentrantLock();
    private volatile EventBus.Subscription subscription;
    private volatile boolean running;

    public ForwardService(EventBus bus, ForwardTargetRepository targets, ForwardStore store, TerminalProfiles profiles,
                          ObjectProvider<SessionRegistry> sessions, ObjectProvider<CommandGateway> gateway,
                          DeviceDirectory directory, NettyResources netty, IntegrationTasks tasks,
                          IntegrationProperties props, Clock clock, OutboundGuard outbound) {
        this.bus = bus;
        this.targets = targets;
        this.profiles = profiles;
        this.sessions = sessions;
        this.directory = directory;
        this.tasks = tasks;
        this.context = new ForwardSpec.Context(netty.group(), props.getForward(), clock, tasks, store,
                gateway::getIfAvailable, outbound);
    }

    @Override
    public void start() {
        running = true;
        reload();
    }

    @Override
    public void stop() {
        running = false;
        lock.lock();
        try {
            unsubscribe();
            runtimes.values().forEach(r -> r.close(Messages.get("forward.closeReason.shutdown")));
            runtimes.clear();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return DEFAULT_PHASE - 100;
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void onConfigChanged(ConfigChanged event) {
        if (event.area() == ConfigChanged.Area.FORWARD && running) {
            reload();
        }
    }

    /** 按库里的配置重建：配置没变的目标保持现有链路不动。 */
    public void reload() {
        lock.lock();
        try {
            Map<Long, ForwardSpec.Target> enabled = new HashMap<>();
            for (ForwardTarget t : targets.findByEnabledTrue()) {
                try {
                    enabled.put(t.getId(), ForwardSpec.Target.of(t));
                } catch (RuntimeException e) {
                    log.error("808 转发目标 {} 配置无效，已跳过", t.getName(), e);
                }
            }
            for (Long id : List.copyOf(runtimes.keySet())) {
                ForwardSpec.Target spec = enabled.get(id);
                if (spec == null || spec.configVersion() != runtimes.get(id).spec().configVersion()) {
                    runtimes.remove(id).close(Messages.get(spec == null ? "forward.closeReason.disabled" : "forward.closeReason.changed"));
                }
            }
            for (ForwardSpec.Target spec : enabled.values()) {
                if (!runtimes.containsKey(spec.id())) {
                    ForwardRuntime r = new ForwardRuntime(spec, context);
                    runtimes.put(spec.id(), r);
                    tasks.run("为转发目标 " + spec.name() + " 建立在线终端的链路", () -> bootstrap(r));
                }
            }
            if (runtimes.isEmpty()) {
                unsubscribe();
            } else if (subscription == null) {
                subscription = bus.subscribe(EventBus.Spec.of("forward-808", EventType.RAW_FRAME,
                        EventType.DEVICE_ONLINE, EventType.DEVICE_OFFLINE).partitions(4).capacity(16_384), this::onEvent);
            }
        } finally {
            lock.unlock();
        }
    }

    private void unsubscribe() {
        if (subscription != null) {
            subscription.close(Duration.ofSeconds(2));
            subscription = null;
        }
    }

    /** 目标刚启用时，给已经在线的终端建链路（不等它们的下一帧）。 */
    private void bootstrap(ForwardRuntime runtime) {
        SessionRegistry registry = sessions.getIfAvailable();
        if (registry == null) {
            return;
        }
        int n = 0;
        for (DeviceSession s : registry.all()) {
            if (s.protocol() == Protocol.JT808 && runtimes.get(runtime.spec().id()) == runtime) {
                runtime.online(directory.resolve(s.terminalId()), version(s.protocolVersion()));
                n++;
            }
        }
        log.info("808 转发目标 {} 已启动，在线终端 {} 台，范围内 {} 台", runtime.spec().name(), n, runtime.size());
    }

    void onEvent(HubEvent event) {
        switch (event) {
            case HubEvent.RawFrameReceived f when f.protocol() == Protocol.JT808 -> onFrame(f);
            case HubEvent.DeviceConnected c when c.session() == null || c.session().protocol() == Protocol.JT808 -> {
                Jt808Version v = c.session() == null ? null : version(c.session().protocolVersion());
                runtimes.values().forEach(r -> r.online(c.device(), v));
            }
            case HubEvent.DeviceDisconnected d when d.protocol() == Protocol.JT808 ->
                    runtimes.values().forEach(r -> r.remove(d.device().terminalId(), Messages.get("forward.closeReason.terminalOffline", d.reason())));
            default -> {
            }
        }
    }

    private void onFrame(HubEvent.RawFrameReceived f) {
        byte[] raw = Jt808Frames.unescape(f.frame());
        if (raw.length < 13) {
            return;
        }
        int msgId = Jt808Frames.msgId(raw);
        if (msgId == MessageId.REGISTER) {
            profiles.observe(f.device().terminalId(), raw);
        }
        for (ForwardRuntime r : runtimes.values()) {
            r.onFrame(f.device(), raw, msgId, f.occurredAt(), this::sessionVersion);
        }
    }

    private Jt808Version sessionVersion(String terminalId) {
        SessionRegistry registry = sessions.getIfAvailable();
        return registry == null ? null
                : registry.find(terminalId).map(s -> version(s.protocolVersion())).orElse(null);
    }

    static Jt808Version version(String text) {
        if (text == null) {
            return null;
        }
        return switch (text.trim()) {
            case "2011" -> Jt808Version.V2011;
            case "2019" -> Jt808Version.V2019;
            default -> Jt808Version.V2013;
        };
    }

    // ======================= 状态 =======================

    /**
     * @param links  链路数（范围内的在线终端）
     * @param online 已鉴权在线的链路数
     */
    public record TargetRuntime(boolean running, int links, long online) {
    }

    public TargetRuntime runtime(long targetId) {
        ForwardRuntime r = runtimes.get(targetId);
        return r == null ? new TargetRuntime(false, 0, 0) : new TargetRuntime(true, r.size(), r.online());
    }

    public List<ForwardLinkStatus> links(long targetId, Predicate<DeviceRef> visible) {
        ForwardRuntime r = runtimes.get(targetId);
        return r == null ? List.of() : r.statuses(visible);
    }

    public boolean reconnect(long targetId, String terminalId) {
        ForwardRuntime r = runtimes.get(targetId);
        return r != null && r.reconnect(terminalId);
    }
}

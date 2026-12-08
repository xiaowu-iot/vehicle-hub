package io.github.xiaowuiot.vehicle.integration.support;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.ops.LinkStatus;
import io.github.xiaowuiot.vehicle.core.ops.LinkStatus.State;
import io.github.xiaowuiot.vehicle.core.ops.LinkStatusProvider;
import io.github.xiaowuiot.vehicle.integration.forward.ForwardService;
import io.github.xiaowuiot.vehicle.integration.forward.ForwardTarget;
import io.github.xiaowuiot.vehicle.integration.forward.ForwardTargetRepository;
import io.github.xiaowuiot.vehicle.integration.gb28181.GbCascadeService;
import io.github.xiaowuiot.vehicle.integration.gb28181.GbCascadeUpstream;
import io.github.xiaowuiot.vehicle.integration.gb28181.GbCascadeUpstreamRepository;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809LinkConfig;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809LinkConfigRepository;
import io.github.xiaowuiot.vehicle.integration.jt809.lower.Jt809LowerService;
import io.github.xiaowuiot.vehicle.integration.jt809.lower.LowerLink;
import io.github.xiaowuiot.vehicle.integration.jt809.upper.Jt809UpperService;
import io.github.xiaowuiot.vehicle.integration.push.PushDispatcher;
import io.github.xiaowuiot.vehicle.integration.push.PushTarget;
import io.github.xiaowuiot.vehicle.integration.push.PushTargetRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 平台互联模块的链路状态：推送目标、808 转发目标、809 作为下级连上级的链路、809 作为上级时接入的下级平台。
 * 功能被配置关掉时对应的服务 Bean 不存在，这里用 ObjectProvider 取，取不到就不列。
 */
@Component
@ConditionalOnHubRole(HubRole.INTEGRATION)
public class IntegrationLinkStatus implements LinkStatusProvider {

    private final PushTargetRepository pushTargets;
    private final ForwardTargetRepository forwardTargets;
    private final Jt809LinkConfigRepository jt809Links;
    private final ObjectProvider<PushDispatcher> push;
    private final ObjectProvider<ForwardService> forward;
    private final ObjectProvider<Jt809LowerService> lower;
    private final ObjectProvider<Jt809UpperService> upper;
    private final GbCascadeUpstreamRepository gbUpstreams;
    private final ObjectProvider<GbCascadeService> gbCascade;

    public IntegrationLinkStatus(PushTargetRepository pushTargets, ForwardTargetRepository forwardTargets,
                                 Jt809LinkConfigRepository jt809Links, ObjectProvider<PushDispatcher> push,
                                 ObjectProvider<ForwardService> forward, ObjectProvider<Jt809LowerService> lower,
                                 ObjectProvider<Jt809UpperService> upper, GbCascadeUpstreamRepository gbUpstreams,
                                 ObjectProvider<GbCascadeService> gbCascade) {
        this.pushTargets = pushTargets;
        this.forwardTargets = forwardTargets;
        this.jt809Links = jt809Links;
        this.push = push;
        this.forward = forward;
        this.lower = lower;
        this.upper = upper;
        this.gbUpstreams = gbUpstreams;
        this.gbCascade = gbCascade;
    }

    @Override
    public List<LinkStatus> links() {
        List<LinkStatus> out = new ArrayList<>();
        push.ifAvailable(d -> pushTargets.findAll().forEach(t -> out.add(push(d, t))));
        forward.ifAvailable(f -> forwardTargets.findAll().forEach(t -> out.add(forward(f, t))));
        lower.ifAvailable(l -> jt809Links.findAll().forEach(c -> out.add(lower(l, c))));
        upper.ifAvailable(u -> u.sessions().forEach(s -> out.add(new LinkStatus("jt809-upper",
                String.valueOf(s.subordinateId()), s.name(), s.downLinkConnected() ? State.UP : State.DEGRADED,
                Messages.get("ops.jt809Upper.detail", s.remoteAddress(), s.locations()), s.lastActiveAt()))));
        gbCascade.ifAvailable(g -> gbUpstreams.findAll().forEach(u -> out.add(gbCascade(g, u))));
        return out;
    }

    static LinkStatus push(PushDispatcher dispatcher, PushTarget t) {
        String id = String.valueOf(t.getId());
        if (!t.isEnabled()) {
            return new LinkStatus("push", id, t.getName(), State.STOPPED, null, null);
        }
        PushDispatcher.Runtime r = dispatcher.runtime(t.getId());
        State state;
        if (!r.running() || r.breaker() == CircuitBreaker.State.OPEN) {
            state = State.DOWN;
        } else if (r.consecutiveFailures() > 0 || r.outboxPending() > 0) {
            state = State.DEGRADED;
        } else {
            state = State.UP;
        }
        String detail = Messages.get("ops.push.detail", r.queued(), r.outboxPending(), r.deadLetters());
        if (state != State.UP && r.lastError() != null) {
            detail = detail + " · " + r.lastError();
        }
        return new LinkStatus("push", id, t.getName(), state, detail, r.lastErrorAt());
    }

    static LinkStatus forward(ForwardService service, ForwardTarget t) {
        String id = String.valueOf(t.getId());
        if (!t.isEnabled()) {
            return new LinkStatus("forward", id, t.getName(), State.STOPPED, null, null);
        }
        ForwardService.TargetRuntime r = service.runtime(t.getId());
        State state;
        if (!r.running()) {
            state = State.DOWN;
        } else if (r.links() == 0 || r.online() == r.links()) {
            state = State.UP;
        } else {
            state = r.online() == 0 ? State.DOWN : State.DEGRADED;
        }
        return new LinkStatus("forward", id, t.getName(), state,
                Messages.get("ops.forward.detail", r.online(), r.links()), null);
    }

    static LinkStatus gbCascade(GbCascadeService service, GbCascadeUpstream u) {
        String id = String.valueOf(u.getId());
        if (!u.isEnabled()) {
            return new LinkStatus("gb28181-cascade", id, u.getName(), State.STOPPED, null, null);
        }
        var st = service.runtime(u.getId()).orElse(null);
        if (st == null) {
            return new LinkStatus("gb28181-cascade", id, u.getName(), State.DOWN, service.status().startError(), null);
        }
        State state = switch (st.state()) {
            case REGISTERED -> st.keepaliveMisses() > 0 ? State.DEGRADED : State.UP;
            case CONNECTING, REGISTERING -> State.DEGRADED;
            default -> State.DOWN;
        };
        String detail = Messages.get("ops.gbCascade.detail", service.plays(u.getId()).size(), st.subscriptions());
        if (state != State.UP && st.reason() != null) {
            detail = detail + " · " + st.reason();
        }
        long at = st.registeredAt() > 0 ? st.registeredAt() : 0;
        return new LinkStatus("gb28181-cascade", id, u.getName(), state, detail,
                at > 0 ? java.time.Instant.ofEpochMilli(at) : null);
    }

    static LinkStatus lower(Jt809LowerService service, Jt809LinkConfig c) {
        String id = String.valueOf(c.getId());
        if (!c.isEnabled()) {
            return new LinkStatus("jt809-lower", id, c.getName(), State.STOPPED, null, null);
        }
        Jt809LowerService.LinkRuntime r = service.linkRuntime(c.getId());
        LowerLink.Status link = r.link();
        if (!r.running() || link == null) {
            return new LinkStatus("jt809-lower", id, c.getName(), State.DOWN, r.startError(), null);
        }
        State state = !link.loggedIn() ? State.DOWN : link.downLinkConnected() ? State.UP : State.DEGRADED;
        String detail = Messages.get("ops.jt809Lower.detail", link.sentLocations(), link.buffered());
        if (state != State.UP && link.lastError() != null) {
            detail = detail + " · " + link.lastError();
        }
        return new LinkStatus("jt809-lower", id, c.getName(), state, detail,
                link.loggedIn() ? link.loggedInAt() : link.lastErrorAt());
    }
}

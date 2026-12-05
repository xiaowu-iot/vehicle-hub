package io.github.xiaowuiot.vehicle.ai.tool;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.agent.AgentTool;
import io.github.xiaowuiot.vehicle.ai.agent.Schemas;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809AdminService;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809Event;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809EventKind;
import io.github.xiaowuiot.vehicle.integration.jt809.Jt809EventStore;
import io.github.xiaowuiot.vehicle.integration.jt809.lower.Jt809LowerService;
import io.github.xiaowuiot.vehicle.integration.jt809.lower.LowerLink;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;

/**
 * 809 上报链路状态（我方作为下级平台）：是否登录、从链路、缓存、最近错误，以及待回答的查岗 / 督办数。
 */
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class Jt809LinkStatusTool implements AgentTool {

    private static final JsonNode SCHEMA = Schemas.object().build();

    private final ObjectProvider<Jt809AdminService> admin;
    private final ObjectProvider<Jt809EventStore> events;

    /**
     * @param loggedIn          主链路已登录
     * @param downLinkConnected 从链路已建立
     * @param buffered          链路断开期间缓存待补发的定位数
     */
    public record LinkStatus(long id, String name, String upperHost, int upperPort, boolean enabled, boolean running,
                             boolean loggedIn, boolean downLinkConnected, Instant loggedInAt, int buffered,
                             long reconnects, String lastError, Instant lastErrorAt, String startError) {
    }

    /**
     * @param pendingPostQueries 待回答的查岗
     * @param pendingSupervision 待处理的报警督办
     */
    public record Result(List<LinkStatus> links, long pendingPostQueries, long pendingSupervision) {
    }

    @Override
    public String name() {
        return "jt809_link_status";
    }

    @Override
    public String description() {
        return "查看 JT/T 809 上报链路（本平台作为下级向上级平台上报）的状态：主链路是否登录、从链路是否建立、缓存待补发数、"
                + "重连次数、最近错误，以及待回答的查岗和待处理的督办数量。";
    }

    @Override
    public JsonNode inputSchema() {
        return SCHEMA;
    }

    @Override
    public boolean readOnly() {
        return true;
    }

    @Override
    public String permission() {
        return "jt809:view";
    }

    @Override
    public boolean available() {
        return admin.getIfAvailable() != null;
    }

    @Override
    public ToolResult invoke(JsonNode args, ToolContext ctx) {
        List<LinkStatus> links = admin.getObject().links().stream().map(l -> {
            Jt809LowerService.LinkRuntime rt = l.runtime();
            LowerLink.Status s = rt == null ? null : rt.link();
            return new LinkStatus(l.id(), l.name(), l.upperHost(), l.upperPort(), l.enabled(), rt != null && rt.running(),
                    s != null && s.loggedIn(), s != null && s.downLinkConnected(), s == null ? null : s.loggedInAt(),
                    s == null ? 0 : s.buffered(), s == null ? 0 : s.reconnects(), s == null ? null : s.lastError(),
                    s == null ? null : s.lastErrorAt(), rt == null ? null : rt.startError());
        }).toList();
        Jt809EventStore store = events.getIfAvailable();
        long postQueries = store == null ? 0 : store.search(Jt809Event.Role.LOWER, null, Jt809EventKind.POST_QUERY,
                Jt809Event.Status.PENDING, 1, 1).total();
        long supervision = store == null ? 0 : store.search(Jt809Event.Role.LOWER, null, Jt809EventKind.URGE_TODO,
                Jt809Event.Status.PENDING, 1, 1).total();
        long down = links.stream().filter(l -> l.enabled() && !l.loggedIn()).count();
        return ToolResult.data(new Result(links, postQueries, supervision),
                Messages.get("ai.tool.link809.summary").formatted(links.size(), down, postQueries));
    }
}

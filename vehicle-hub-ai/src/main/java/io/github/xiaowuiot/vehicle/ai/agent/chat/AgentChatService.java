package io.github.xiaowuiot.vehicle.ai.agent.chat;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.AiError;
import io.github.xiaowuiot.vehicle.ai.AiProperties;
import io.github.xiaowuiot.vehicle.ai.agent.AgentEvent;
import io.github.xiaowuiot.vehicle.ai.agent.AgentOutcome;
import io.github.xiaowuiot.vehicle.ai.agent.AgentPrompts;
import io.github.xiaowuiot.vehicle.ai.agent.AgentRunner;
import io.github.xiaowuiot.vehicle.ai.agent.AiSecurity;
import io.github.xiaowuiot.vehicle.ai.agent.ToolContext;
import io.github.xiaowuiot.vehicle.ai.agent.ToolInvoker;
import io.github.xiaowuiot.vehicle.ai.agent.ToolRegistry;
import io.github.xiaowuiot.vehicle.ai.agent.ToolSource;
import io.github.xiaowuiot.vehicle.ai.model.ChatMessage;
import io.github.xiaowuiot.vehicle.ai.model.ModelGateway;
import io.github.xiaowuiot.vehicle.ai.model.ModelRole;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.security.AuthPrincipal;
import io.github.xiaowuiot.vehicle.platform.security.SecurityContexts;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Clock;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 平台助手对话：在虚拟线程里跑 Agent 循环（带着当前用户的 SecurityContext），过程事件经 SSE 推给前端，结束后存库。
 * 同一会话同时只允许一轮在跑，否则历史会交错。
 */
@Slf4j
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class AgentChatService {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final ConversationService conversations;
    private final ModelGateway gateway;
    private final ToolRegistry registry;
    private final ToolInvoker invoker;
    private final AiProperties props;
    private final ZoneId zone;
    private final Clock clock;
    private final Set<Long> running = ConcurrentHashMap.newKeySet();

    public SseEmitter chat(Long conversationId, String message) {
        if (!gateway.available(ModelRole.CHAT)) {
            throw BizException.i18n(AiError.MODEL_NOT_CONFIGURED, "ai.model.chatMissing");
        }
        AuthPrincipal user = SecurityContexts.requirePrincipal();
        AiConversation conversation = conversationId == null ? conversations.start(user.userId(), message)
                : conversations.owned(conversationId, user.userId());
        long id = conversation.getId();
        if (!running.add(id)) {
            throw new BizException(AiError.CONVERSATION_BUSY);
        }
        SseEmitter emitter = new SseEmitter(props.getAgent().getTimeout().plusSeconds(30).toMillis());
        try {
            List<ChatMessage> history = conversations.history(id);
            AiSecurity.startVirtual("vh-ai-chat-" + id, () -> run(emitter, conversation, user, history, message));
        } catch (RuntimeException e) {
            running.remove(id);
            throw e;
        }
        return emitter;
    }

    private void run(SseEmitter emitter, AiConversation conversation, AuthPrincipal user, List<ChatMessage> history,
                     String message) {
        long id = conversation.getId();
        AtomicBoolean clientGone = new AtomicBoolean();
        try {
            send(emitter, new AgentEvent.Started(id, conversation.getTitle()), clientGone);
            ToolContext ctx = ToolContext.current(ToolSource.AGENT, id, true);
            String note = Messages.get("ai.chat.note").formatted(TIME.format(clock.instant().atZone(zone)), zone.getId(),
                    user.displayName() == null || user.displayName().isBlank() ? user.username() : user.displayName());
            AgentRunner runner = new AgentRunner(gateway.caller(), invoker, props.getAgent(), clock);
            AgentOutcome outcome = runner.run(new AgentRunner.Task(AgentPrompts.system(), history,
                            ChatMessage.User.text(note + "\n" + message), ToolRegistry.specs(registry.usable(ctx)), ctx),
                    event -> send(emitter, event, clientGone));
            conversations.append(id, message, note, outcome.produced(), outcome.actionIds(), outcome.usage());
            log.info("助手会话 {}（{}）一轮结束：{}，{} 步，token {}/{}", id, user.username(), outcome.stop(),
                    outcome.steps(), outcome.usage().input(), outcome.usage().output());
        } catch (RuntimeException e) {
            log.warn("助手会话 {} 出错", id, e);
            send(emitter, new AgentEvent.Failed(e instanceof BizException b ? b.getError().code() : 500,
                    e instanceof BizException ? e.getMessage() : Messages.get("ai.chat.failed")), clientGone);
        } finally {
            running.remove(id);
            if (!clientGone.get()) {
                try {
                    emitter.send(SseEmitter.event().name("done").data("{}", MediaType.APPLICATION_JSON));
                } catch (IOException | IllegalStateException ignored) {
                    // 前端已断开
                }
                emitter.complete();
            }
        }
    }

    /** 前端断开不影响本轮继续跑完并存库，只是不再推送。 */
    private static void send(SseEmitter emitter, AgentEvent event, AtomicBoolean clientGone) {
        if (clientGone.get()) {
            return;
        }
        try {
            emitter.send(SseEmitter.event().name(event.name()).data(event, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException e) {
            clientGone.set(true);
        }
    }
}

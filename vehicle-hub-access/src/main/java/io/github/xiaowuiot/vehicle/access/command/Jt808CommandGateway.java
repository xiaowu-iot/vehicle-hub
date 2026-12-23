package io.github.xiaowuiot.vehicle.access.command;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import org.springframework.context.i18n.LocaleContextHolder;

import io.github.xiaowuiot.protocol.codec.session.Session;
import io.github.xiaowuiot.protocol.codec.session.SessionManager;
import io.github.xiaowuiot.protocol.jt1078.Jt1078Bodies;
import io.github.xiaowuiot.protocol.jt808.Jt808Message;
import io.github.xiaowuiot.protocol.jt808.body.GeneralResponse;
import io.github.xiaowuiot.protocol.jt808.body.Jt808Body;
import io.github.xiaowuiot.protocol.jt808.server.Jt808CommandSender;
import io.github.xiaowuiot.vehicle.access.adas.AttachmentRequests;
import io.github.xiaowuiot.vehicle.access.session.DeviceResolver;
import io.github.xiaowuiot.vehicle.core.command.CommandGateway;
import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.CommandReplied;
import lombok.extern.slf4j.Slf4j;

import java.nio.channels.ClosedChannelException;
import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * 单机版指令网关：终端就连在本进程的 808 接入服务上。
 * <p>
 * 流程：查会话 → 翻译成 808 消息 → 交给协议库下发并等应答（按流水号或应答类型匹配，大消息自动分包）
 * → 应答翻译成 {@link CommandReply}，同时发 {@link CommandReplied} 事件。
 * <p>
 * 线程：协议库在 IO 线程（应答）或时间轮线程（超时）上完成 future。结果统一切到虚拟线程上再交给调用方，
 * 调用方在回调里做什么（写库、再发指令）都不会卡住接入链路。
 */
@Slf4j
public class Jt808CommandGateway implements CommandGateway, AutoCloseable {

    private final Supplier<Jt808CommandSender> sender;
    private final SessionManager sessions;
    private final Jt808CommandTranslator translator;
    private final Jt808ReplyTranslator replies;
    private final AttachmentRequests attachmentRequests;
    private final EventBus bus;
    private final DeviceResolver resolver;
    private final Clock clock;
    private final LateReplies lateReplies;
    private final ResourceListWaits resourceLists;
    private final ExecutorService callbacks = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("vh-command-", 0).factory());

    /**
     * @param sender 协议库的指令发送器（由 808 服务持有；网关只依赖这个函数，不依赖服务类本身）
     */
    public Jt808CommandGateway(Supplier<Jt808CommandSender> sender, SessionManager sessions,
                               Jt808CommandTranslator translator, Jt808ReplyTranslator replies,
                               AttachmentRequests attachmentRequests, EventBus bus, DeviceResolver resolver,
                               LateReplies lateReplies, ResourceListWaits resourceLists, Clock clock) {
        this.sender = sender;
        this.sessions = sessions;
        this.translator = translator;
        this.replies = replies;
        this.attachmentRequests = attachmentRequests;
        this.bus = bus;
        this.resolver = resolver;
        this.lateReplies = lateReplies;
        this.resourceLists = resourceLists;
        this.clock = clock;
    }

    @Override
    public CompletableFuture<CommandReply> send(String terminalId, DeviceCommand command, Duration timeout) {
        if (!online(terminalId)) {
            return CompletableFuture.failedFuture(offline(terminalId));
        }
        List<Jt808Request> requests;
        try {
            requests = prepare(terminalId, command);
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(invalid(command, e));
        }
        long timeoutMillis = (timeout == null || timeout.isNegative() || timeout.isZero() ? DEFAULT_TIMEOUT : timeout)
                .toMillis();
        log.debug("下发 {} → {}：{}", command.displayName(), terminalId, requests);
        // 多条消息（多边形、路线）依次下发：前一条成功才发下一条，结果取最后一条或第一条失败的
        CompletableFuture<CommandReply> chain = dispatch(terminalId, command, requests.getFirst(), timeoutMillis);
        for (Jt808Request next : requests.subList(1, requests.size())) {
            chain = chain.thenCompose(reply -> reply.success() ? dispatch(terminalId, command, next, timeoutMillis)
                    : CompletableFuture.completedFuture(reply));
        }
        // 直接以 BizException 结束（不包一层 CompletionException），调用方 exceptionally 里拿到的就是错误码
        CompletableFuture<CommandReply> result = new CompletableFuture<>();
        // 回调在别的线程里执行，错误文案要按发起指令的请求的语言
        Locale locale = Messages.locale();
        chain.whenCompleteAsync((reply, error) -> {
            if (error != null) {
                LocaleContextHolder.setLocale(locale);
                try {
                    result.completeExceptionally(translateError(terminalId, command, error));
                } finally {
                    LocaleContextHolder.resetLocaleContext();
                }
                return;
            }
            bus.publish(new CommandReplied(resolver.jt808(terminalId), reply, reply.repliedAt()));
            result.complete(reply);
        }, this::runCallback);
        return result;
    }

    @Override
    public boolean sendOnly(String terminalId, DeviceCommand command) {
        if (!online(terminalId)) {
            return false;
        }
        List<Jt808Request> requests;
        try {
            requests = prepare(terminalId, command);
        } catch (IllegalArgumentException e) {
            throw invalid(command, e);
        }
        boolean all = true;
        for (Jt808Request r : requests) {
            all &= sender.get().sendOnly(terminalId, r.messageId(), r.body());
        }
        return all;
    }

    private List<Jt808Request> prepare(String terminalId, DeviceCommand command) {
        List<Jt808Request> requests = translator.translate(command);
        if (command instanceof DeviceCommand.UploadAttachments u) {
            // 附件连接上没有终端手机号，靠报警编号把附件归回这台终端
            attachmentRequests.register(u.alarmNo(), terminalId, u.alarmKey());
        }
        return requests;
    }

    private CompletableFuture<CommandReply> dispatch(String terminalId, DeviceCommand command, Jt808Request request,
                                                     long timeoutMillis) {
        lateReplies.sending(terminalId, request.messageId());
        CompletableFuture<Jt808Message> future = request.messageId() == Jt1078Bodies.RESOURCE_QUERY
                ? queryResourceList(terminalId, request, timeoutMillis)
                : transmit(terminalId, request, timeoutMillis);
        future.whenComplete((reply, error) -> {
            if (error != null && unwrap(error) instanceof TimeoutException) {
                // 超时后终端还可能回应答（比如先去连推流地址），记下来，晚到的应答打日志而不是悄悄丢掉
                lateReplies.timedOut(terminalId, request.messageId(), command.displayName(),
                        Duration.ofMillis(timeoutMillis));
            }
        });
        return future.thenApply(reply -> replies.translate(terminalId, request.messageId(), reply, clock.instant()));
    }

    private CompletableFuture<Jt808Message> transmit(String terminalId, Jt808Request request, long timeoutMillis) {
        Jt808CommandSender s = sender.get();
        return request.body() instanceof Jt808Body body
                // 升级包、长文本、多边形可能超过 1023 字节，协议库按需分包并做发送窗口流控；不超长时等同普通下发
                ? s.sendLarge(terminalId, request.messageId(), body, timeoutMillis, TimeUnit.MILLISECONDS)
                : s.send(terminalId, request.messageId(), request.body(), timeoutMillis, TimeUnit.MILLISECONDS);
    }

    /**
     * 查询录像：有的终端先回通用应答「成功」，再上传列表 0x1205，收到「成功」后在剩下的时间里接着等列表。
     * 回「失败」「不支持」的不会再有列表，直接返回。
     */
    private CompletableFuture<Jt808Message> queryResourceList(String terminalId, Jt808Request request,
                                                              long timeoutMillis) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        ResourceListWaits.Wait wait = resourceLists.open(terminalId);
        CompletableFuture<Jt808Message> result;
        try {
            result = transmit(terminalId, request, timeoutMillis).thenCompose(reply -> {
                if (!(reply.getBody() instanceof GeneralResponse g) || !g.isSuccess()) {
                    return CompletableFuture.completedFuture(reply);
                }
                CompletableFuture<Jt808Message> list = new CompletableFuture<>();
                wait.list(g.getReplySerialNo())
                        .orTimeout(Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)
                        .whenComplete((message, error) -> {
                            if (error == null) {
                                list.complete(message);
                            } else {
                                list.completeExceptionally(new AcknowledgedOnlyException());
                            }
                        });
                return list;
            });
        } catch (RuntimeException e) {
            wait.close();
            throw e;
        }
        result.whenComplete((reply, error) -> wait.close());
        return result;
    }

    /** 终端回了通用应答「成功」，但一直没有上传结果。 */
    static final class AcknowledgedOnlyException extends TimeoutException {
    }

    /** 停机过程中执行器已关闭时就地执行，保证调用方的 future 一定会结束。 */
    private void runCallback(Runnable task) {
        try {
            callbacks.execute(task);
        } catch (RejectedExecutionException e) {
            task.run();
        }
    }

    private boolean online(String terminalId) {
        Session session = sessions.get(terminalId);
        return session != null && session.isActive()
                && Jt808CommandSender.PROTOCOL.equals(session.getProtocol());
    }

    private static BizException offline(String terminalId) {
        return BizException.i18n(CommonError.DEVICE_OFFLINE, "access.command.offline", terminalId);
    }

    private static BizException invalid(DeviceCommand command, IllegalArgumentException e) {
        return BizException.i18n(CommonError.BAD_REQUEST, "access.command.invalid", command.displayName(), e.getMessage());
    }

    /** 协议库的异常 → 网关约定的错误码。 */
    static BizException translateError(String terminalId, DeviceCommand command, Throwable error) {
        Throwable cause = unwrap(error);
        return switch (cause) {
            case BizException biz -> biz;
            case AcknowledgedOnlyException a -> BizException.i18n(CommonError.COMMAND_TIMEOUT,
                    "access.command.acknowledgedOnly", terminalId, command.displayName());
            case TimeoutException t -> BizException.i18n(CommonError.COMMAND_TIMEOUT, "access.command.timeout",
                    terminalId, command.displayName());
            case Jt808CommandSender.DeviceOfflineException o -> offline(terminalId);
            // 写出时连接已断开
            case ClosedChannelException c -> offline(terminalId);
            // 流水号回绕一圈还没等到应答：必然早已超时
            case IllegalStateException s -> BizException.i18n(CommonError.COMMAND_TIMEOUT, "access.command.timeout",
                    terminalId, command.displayName());
            default -> new BizException(CommonError.INTERNAL,
                    Messages.get("access.command.failed", command.displayName(), cause.getMessage()), cause);
        };
    }

    private static Throwable unwrap(Throwable e) {
        Throwable t = e;
        while ((t instanceof CompletionException || t instanceof ExecutionException) && t.getCause() != null) {
            t = t.getCause();
        }
        return t;
    }

    @Override
    public void close() {
        callbacks.shutdown();
    }
}

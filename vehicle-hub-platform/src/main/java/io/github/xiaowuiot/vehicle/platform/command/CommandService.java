package io.github.xiaowuiot.vehicle.platform.command;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.command.CommandGateway;
import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.platform.PlatformProperties;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.github.xiaowuiot.vehicle.platform.common.PlatformError;
import io.github.xiaowuiot.vehicle.platform.common.Specs;
import io.github.xiaowuiot.vehicle.platform.device.CachedDeviceDirectory;
import io.github.xiaowuiot.vehicle.platform.security.AuthPrincipal;
import io.github.xiaowuiot.vehicle.platform.security.DataScopeResolver;
import io.github.xiaowuiot.vehicle.platform.security.SecurityContexts;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 下发指令：先落一条记录（已发出），再交给 {@link CommandGateway}；同步模式等应答后返回结果，
 * 异步模式立即返回记录 ID，应答回来后更新记录（前端轮询或从 WebSocket 收 command.reply）。
 */
@Slf4j
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class CommandService {

    private static final int MAX_TEXT = 60_000;

    private final ObjectProvider<CommandGateway> gateways;
    private final CachedDeviceDirectory directory;
    private final AccessGuard guard;
    private final CommandRecordRepository records;
    private final CommandJson commandJson;
    private final DataScopeResolver scopes;
    private final TransactionTemplate tx;
    private final PlatformProperties props;
    private final Clock clock;

    /**
     * @param terminalId     终端号；和 vehicleId 二选一，都给以终端号为准
     * @param vehicleId      车辆（发给它的主终端）
     * @param timeoutSeconds 等应答的超时，默认 10 秒，最长 60 秒
     * @param async          true 不等应答
     */
    public record SendRequest(String terminalId, Long vehicleId, DeviceCommand command, Integer timeoutSeconds,
                              Boolean async) {
    }

    public record CommandView(long id, String terminalId, Long vehicleId, String commandType, String commandName,
                              String payload, CommandRecord.Status status, Integer replyMessageId, String replyBody,
                              String error, boolean async, String operatorName, Instant sentAt, Instant repliedAt) {

        public boolean success() {
            return status == CommandRecord.Status.SUCCESS;
        }
    }

    public record CommandQuery(String terminalId, Long vehicleId, CommandRecord.Status status, Instant from,
                               Instant to) {
    }

    public CommandView send(SendRequest req) {
        if (req.command() == null) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "platform.command.missing");
        }
        CommandJson.Type type = CommandJson.Type.of(req.command())
                .orElseThrow(() -> BizException.i18n(CommonError.BAD_REQUEST, "platform.command.unsupportedHere", req.command().displayName()));
        DeviceRef device = target(req);
        guard.checkTerminal(device.terminalId());
        CommandGateway gateway = gateways.getIfAvailable();
        if (gateway == null) {
            throw new BizException(PlatformError.COMMAND_UNAVAILABLE);
        }
        Duration timeout = timeout(req.timeoutSeconds());
        boolean async = Boolean.TRUE.equals(req.async());
        CommandRecord record = tx.execute(s -> records.save(newRecord(device, type, req.command(), async)));
        long id = record.getId();

        CompletableFuture<CommandReply> future;
        try {
            future = gateway.send(device.terminalId(), req.command(), timeout);
        } catch (RuntimeException e) {
            future = CompletableFuture.failedFuture(e);
        }
        if (async) {
            future.whenComplete((reply, error) -> complete(id, reply, error));
            return view(record);
        }
        try {
            // 网关自己会按 timeout 结束 future，这里多等一点作为兜底
            complete(id, future.get(timeout.toMillis() + 2000, TimeUnit.MILLISECONDS), null);
        } catch (ExecutionException e) {
            complete(id, null, e.getCause());
        } catch (TimeoutException e) {
            complete(id, null, new BizException(CommonError.COMMAND_TIMEOUT));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            complete(id, null, e);
        }
        return records.findById(id).map(CommandService::view).orElseThrow();
    }

    public PageResult<CommandView> page(CommandQuery q, PageQuery page) {
        var spec = scopes.current().<CommandRecord>spec("orgId")
                .and(Specs.eq("terminalId", q.terminalId()))
                .and(Specs.eq("vehicleId", q.vehicleId()))
                .and(Specs.eq("status", q.status()))
                .and(Specs.between("sentAt", q.from(), q.to()));
        return PageQuery.result(records.findAll(spec, page.pageable(Sort.by(Sort.Direction.DESC, "sentAt"))),
                CommandService::view);
    }

    public CommandView get(long id) {
        CommandRecord r = records.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("platform.entity.command")));
        scopes.checkOrg(r.getOrgId());
        return view(r);
    }

    /** 启动时把上次没等到应答的记录标为超时。 */
    @EventListener(ApplicationReadyEvent.class)
    public void expireStalePending() {
        try {
            Integer n = tx.execute(s -> records.expirePending(clock.instant().minus(props.getCommand().getMaxTimeout()),
                    Messages.get("platform.command.restartNoReply")));
            if (n != null && n > 0) {
                log.info("{} 条指令记录在上次停机前未收到应答，已标为超时", n);
            }
        } catch (RuntimeException e) {
            log.warn("整理未完成的指令记录失败：{}", e.toString());
        }
    }

    private DeviceRef target(SendRequest req) {
        if (req.terminalId() != null && !req.terminalId().isBlank()) {
            return directory.resolve(req.terminalId().trim());
        }
        if (req.vehicleId() == null) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "platform.command.targetRequired");
        }
        guard.checkVehicle(req.vehicleId());
        return directory.findByVehicle(req.vehicleId())
                .orElseThrow(() -> new BizException(PlatformError.VEHICLE_NOT_BOUND));
    }

    private Duration timeout(Integer seconds) {
        Duration max = props.getCommand().getMaxTimeout();
        if (seconds == null) {
            return props.getCommand().getDefaultTimeout();
        }
        return Duration.ofSeconds(Math.clamp(seconds, 1, max.toSeconds()));
    }

    private CommandRecord newRecord(DeviceRef device, CommandJson.Type type, DeviceCommand command, boolean async) {
        AuthPrincipal user = SecurityContexts.principal().orElse(null);
        CommandRecord r = new CommandRecord();
        r.setTerminalId(device.terminalId());
        r.setVehicleId(device.vehicleId());
        r.setOrgId(device.orgId());
        r.setCommandType(type.name());
        r.setCommandName(command.displayName());
        r.setPayload(truncate(commandJson.payload(command)));
        r.setStatus(CommandRecord.Status.PENDING);
        r.setAsync(async);
        r.setOperatorId(user == null ? null : user.userId());
        r.setOperatorName(user == null ? "system" : user.username());
        r.setSentAt(clock.instant());
        return r;
    }

    /** 记录结果。异步模式下在网关的回调线程里执行，自己开事务。 */
    void complete(long id, CommandReply reply, Throwable error) {
        try {
            tx.executeWithoutResult(s -> records.findById(id).ifPresent(r -> {
                if (reply != null) {
                    r.setStatus(switch (reply.status()) {
                        case SUCCESS, ALARM_CONFIRMED -> CommandRecord.Status.SUCCESS;
                        case UNSUPPORTED -> CommandRecord.Status.UNSUPPORTED;
                        case FAILURE, BAD_MESSAGE -> CommandRecord.Status.FAILURE;
                    });
                    r.setReplyMessageId(reply.replyMessageId());
                    r.setReplyBody(reply.body() == null ? null : truncate(body(reply.body())));
                    r.setRepliedAt(reply.repliedAt() != null ? reply.repliedAt() : clock.instant());
                } else {
                    Throwable cause = error instanceof CompletionException c && c.getCause() != null ? c.getCause() : error;
                    r.setStatus(statusOf(cause));
                    r.setError(cause instanceof BizException b ? b.getMessage()
                            : cause == null ? null : cause.getClass().getSimpleName());
                    r.setRepliedAt(clock.instant());
                }
            }));
        } catch (RuntimeException e) {
            log.warn("更新指令记录 {} 失败：{}", id, e.toString());
        }
    }

    private static CommandRecord.Status statusOf(Throwable cause) {
        if (cause instanceof BizException b && b.getError() instanceof CommonError ce) {
            return switch (ce) {
                case DEVICE_OFFLINE -> CommandRecord.Status.OFFLINE;
                case COMMAND_TIMEOUT -> CommandRecord.Status.TIMEOUT;
                case COMMAND_UNSUPPORTED -> CommandRecord.Status.UNSUPPORTED;
                case COMMAND_REJECTED -> CommandRecord.Status.FAILURE;
                default -> CommandRecord.Status.ERROR;
            };
        }
        return CommandRecord.Status.ERROR;
    }

    private String body(Object body) {
        try {
            return commandJson.write(body);
        } catch (JacksonException e) {
            return String.valueOf(body);
        }
    }

    private static String truncate(String s) {
        return s == null || s.length() <= MAX_TEXT ? s : s.substring(0, MAX_TEXT) + "…";
    }

    static CommandView view(CommandRecord r) {
        return new CommandView(r.getId(), r.getTerminalId(), r.getVehicleId(), r.getCommandType(), r.getCommandName(),
                r.getPayload(), r.getStatus(), r.getReplyMessageId(), r.getReplyBody(), r.getError(), r.isAsync(),
                r.getOperatorName(), r.getSentAt(), r.getRepliedAt());
    }
}

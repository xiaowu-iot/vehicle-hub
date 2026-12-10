package io.github.xiaowuiot.vehicle.media.stream;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;

import io.github.xiaowuiot.vehicle.core.command.CommandGateway;
import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * 1078 信令：把流的用途翻译成开流 / 关流指令，经 core 的 {@link CommandGateway} 送到终端（走 808 连接）。
 * <p>
 * 指令网关由接入角色提供；媒体角色单独部署、本进程没有网关时，开流直接失败，关流只记日志。
 * 关流用只发不等（{@code sendOnly}）并放到虚拟线程里执行：关流可能发生在 Netty IO 线程上（推流断开），不能被网关拖住。
 */
@Slf4j
public class StreamSignaling {

    private static final String NO_TIME = "000000000000";

    private final Supplier<CommandGateway> gateway;
    private final MediaEndpoint endpoint;
    private final DateTimeFormatter terminalTime;
    private final Duration timeout;
    private final Executor stopExecutor;

    /**
     * @param gateway      指令网关，没有时返回 null
     * @param zone         终端时区（录像时间按终端本地时间传）
     * @param stopExecutor 执行关流指令的线程，测试里传 {@code Runnable::run}
     */
    public StreamSignaling(Supplier<CommandGateway> gateway, MediaEndpoint endpoint, ZoneId zone, Duration timeout,
                           Executor stopExecutor) {
        this.gateway = gateway;
        this.endpoint = endpoint;
        this.terminalTime = DateTimeFormatter.ofPattern("yyMMddHHmmss").withZone(zone);
        this.timeout = timeout;
        this.stopExecutor = stopExecutor;
    }

    public CompletableFuture<CommandReply> start(StreamSpec spec) {
        CommandGateway g = gateway.get();
        if (g == null) {
            return CompletableFuture.failedFuture(unavailable());
        }
        // 终端连不上下发的推流地址时，往往表现为应答超时：把地址带进错误信息，一眼能看出是不是地址配错了
        Locale locale = Messages.locale();
        String target = target(spec);
        return g.send(spec.terminalId(), startCommand(spec), timeout)
                .exceptionallyCompose(e -> CompletableFuture.failedFuture(withTarget(e, target, locale)));
    }

    /** 开流指令里下发给终端的推流地址 {@code host:port}。 */
    public String target(StreamSpec spec) {
        int port = spec instanceof StreamSpec.Playback ? endpoint.playbackPort() : endpoint.livePort();
        return endpoint.host() + ":" + port;
    }

    static Throwable withTarget(Throwable e, String target, Locale locale) {
        Throwable t = e instanceof CompletionException && e.getCause() != null ? e.getCause() : e;
        if (t instanceof BizException b && b.getError() == CommonError.COMMAND_TIMEOUT) {
            return new BizException(b.getError(), Messages.get(locale, "media.stream.startTimeout", b.getMessage(), target));
        }
        return e;
    }

    /** 让终端停推，只发不等。终端不在线就算了：它下线时推流连接也断了。 */
    public void stop(StreamSpec spec) {
        DeviceCommand command = stopCommand(spec);
        stopExecutor.execute(() -> {
            CommandGateway g = gateway.get();
            try {
                if (g == null || !g.sendOnly(spec.terminalId(), command)) {
                    log.info("{} 关闭{}的指令没有发出（终端不在线或本节点无指令网关）", spec.streamId(), spec.purpose());
                }
            } catch (RuntimeException e) {
                log.warn("{} 下发关闭{}指令失败：{}", spec.streamId(), spec.purpose(), e.toString());
            }
        });
    }

    /** 下发任意指令并等应答（查录像、回放控制），网关缺失时以 UNAVAILABLE 失败。 */
    public CompletableFuture<CommandReply> send(String terminalId, DeviceCommand command) {
        CommandGateway g = gateway.get();
        return g == null ? CompletableFuture.failedFuture(unavailable()) : g.send(terminalId, command, timeout);
    }

    public Duration timeout() {
        return timeout;
    }

    DeviceCommand startCommand(StreamSpec spec) {
        return switch (spec) {
            case StreamSpec.Live l -> new DeviceCommand.StartLive(endpoint.host(), endpoint.livePort(), 0, l.channel(),
                    l.audio() ? 0 : 1, l.streamType().code());
            case StreamSpec.Talk t -> new DeviceCommand.StartLive(endpoint.host(), endpoint.livePort(), 0, t.channel(),
                    2, 0);
            case StreamSpec.Playback p -> new DeviceCommand.StartPlayback(endpoint.host(), endpoint.playbackPort(), 0,
                    p.channel(), p.mediaType(), p.streamType(), p.storageType(), p.playMode(), p.speed(),
                    terminalTime(p.start()), terminalTime(p.end()));
        };
    }

    DeviceCommand stopCommand(StreamSpec spec) {
        return switch (spec) {
            case StreamSpec.Live l -> new DeviceCommand.ControlLive(l.channel(), 0, 0, 0);
            case StreamSpec.Talk t -> new DeviceCommand.ControlLive(t.channel(), 4, 0, 0);
            case StreamSpec.Playback p -> new DeviceCommand.ControlPlayback(p.channel(), 2, 0, NO_TIME);
        };
    }

    /** 终端本地时间 yyMMddHHmmss，空表示不限（全 0）。 */
    public String terminalTime(Instant time) {
        return time == null ? NO_TIME : terminalTime.format(time);
    }

    private static BizException unavailable() {
        return BizException.i18n(CommonError.UNAVAILABLE, "media.stream.noGateway");
    }
}

package io.github.xiaowuiot.vehicle.access.adas;

import io.github.xiaowuiot.vehicle.access.support.ProxyProtocols;

import io.github.xiaowuiot.protocol.adas.AsyncAttachmentListener;
import io.github.xiaowuiot.protocol.adas.AttachmentBodies.AlarmAttachmentInfo;
import io.github.xiaowuiot.protocol.adas.AttachmentBodies.FileInfo;
import io.github.xiaowuiot.protocol.adas.AttachmentServer;
import io.github.xiaowuiot.protocol.codec.util.RateLimitedLog;
import io.github.xiaowuiot.vehicle.access.AccessProperties;
import io.github.xiaowuiot.vehicle.access.metrics.AccessMetrics;
import io.github.xiaowuiot.vehicle.access.session.DeviceResolver;
import io.github.xiaowuiot.vehicle.access.support.BlockingTasks;
import io.github.xiaowuiot.vehicle.access.support.ManagedServer;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.AttachmentReceived;
import io.github.xiaowuiot.vehicle.core.storage.FileStore;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * 主动安全报警附件服务（协议库的 {@link AttachmentServer}）。
 * <p>
 * 协议库负责按偏移拼装、找缺口、要求补传；这里只处理「一个文件收齐了」：写入文件存储（分类 attachment），
 * 再发 {@link AttachmentReceived}。回调用的是 {@link AsyncAttachmentListener}：存储成功之后协议库才回 0x9212「完成」，
 * 终端这时才会删掉本地文件；存储失败（磁盘满、对象存储不可用、阻塞任务并发已满）协议库回 0x9212「补传整个文件」，
 * 终端从头再传，附件不会丢。
 * <p>
 * 报警编号是平台下发 0x9208 时分配的，用它把附件归回到终端（附件连接上没有终端手机号）。
 */
@Slf4j
public final class AttachmentAccessServer extends ManagedServer {

    public static final String FILE_CATEGORY = "attachment";

    /** 一个数据帧最多带多少字节：终端一般按 64KB 以内分块，留足余量。 */
    private static final int MAX_CHUNK_LENGTH = 1024 * 1024;

    /** 存储故障时每个附件都会失败，日志限流。 */
    private static final RateLimitedLog STORE_FAILURE_LOG =
            new RateLimitedLog(LoggerFactory.getLogger(AttachmentAccessServer.class), 1000);

    /** 拒收的附件可能成批来（扫描、伪造上传），日志限流。 */
    private static final RateLimitedLog UNREQUESTED_LOG =
            new RateLimitedLog(LoggerFactory.getLogger(AttachmentAccessServer.class), 1000);

    private final AttachmentServer server;
    private final AccessProperties.Adas config;
    private final FileStore fileStore;
    private final BlockingTasks blockingTasks;
    private final AttachmentRequests requests;
    private final DeviceResolver resolver;
    private final EventBus bus;
    private final Clock clock;

    public AttachmentAccessServer(AccessProperties.Adas config, FileStore fileStore, BlockingTasks blockingTasks,
                                  AttachmentRequests requests, DeviceResolver resolver, EventBus bus,
                                  AccessMetrics metrics, Clock clock) {
        this.config = config;
        this.fileStore = fileStore;
        this.blockingTasks = blockingTasks;
        this.requests = requests;
        this.resolver = resolver;
        this.bus = bus;
        this.clock = clock;
        // 附件端口上的 0x1210~0x1212 扩展由协议库在创建时自动登记
        this.server = AttachmentServer.builder()
                .port(config.getPort())
                .bindAddress(config.getBindAddress())
                .idleSeconds(config.getIdleSeconds())
                .workerThreads(config.getWorkerThreads())
                .maxFileSize(config.getMaxFileSize().toBytes())
                .maxChunkLength(MAX_CHUNK_LENGTH)
                .maxInFlightBytes(config.getMaxInFlight().toBytes())
                .connectionLimits(config.getMaxConnections(), config.getMaxConnectionsPerIp())
                // 附件帧不进原始报文记录（一帧几十 KB，也没人查），省掉协议库自带的那一份
                .rawRecording(false)
                .asyncListener(this::store)
                .build();
        // 前面有负载均衡做 TLS 卸载时，从 PROXY 头拿设备真实地址（默认关闭）
        server.getTcpServer().setProxyProtocol(ProxyProtocols.of(config.getProxyProtocol()));
        metrics.bindServer("adas-attachment", server.getTcpServer());
    }

    /**
     * IO 线程上回调：文件内容已在内存里，落盘交给虚拟线程；返回的 stage 成功，协议库才回「完成」。
     * 失败时 stage 原样异常完成，协议库据此要求终端重传整个文件。
     */
    CompletionStage<Void> store(AlarmAttachmentInfo info, FileInfo file, byte[] data) {
        Optional<AttachmentRequests.Request> request = requests.find(info.alarmNo);
        if (request.isEmpty() && !config.isAcceptUnrequested()) {
            // 平台没让传的附件不落盘：附件端口不鉴权，伪造的上传不能占存储
            UNREQUESTED_LOG.warn("拒收没有下发记录的附件",
                    "终端 ID %s，报警编号 %s，文件 %s，%d 字节".formatted(info.terminalId, info.alarmNo, file.name, data.length),
                    null);
            return CompletableFuture.failedFuture(new IllegalStateException("没有下发记录的附件：" + info.alarmNo));
        }
        DeviceRef device = request.map(r -> resolver.jt808(r.terminalId()))
                // 平台重启后丢了下发记录：只能用附件里的终端 ID，平台据报警编号自行关联
                .orElseGet(() -> DeviceRef.unregistered(info.terminalId));
        String alarmKey = request.map(AttachmentRequests.Request::alarmKey).orElseGet(() -> AlarmKeys.encode(info.mark));
        return blockingTasks.submit(() -> fileStore.put(FILE_CATEGORY, file.name, data))
                .thenAccept(key -> bus.publish(new AttachmentReceived(device, alarmKey, info.alarmNo, file.name, key,
                        data.length, clock.instant())))
                .whenComplete((v, e) -> {
                    if (e != null) {
                        STORE_FAILURE_LOG.warn("保存报警附件失败，已要求终端重传",
                                "终端 %s，报警编号 %s，文件 %s".formatted(device.terminalId(), info.alarmNo, file.name), e);
                    }
                });
    }

    /** 实际监听的端口（配置成 0 时由系统分配，启动后才知道）。 */
    public int port() {
        return server.getPort();
    }

    /** 下发给终端的端口：配置了映射端口用映射端口，否则用实际监听端口。 */
    public int publicPort() {
        return config.getPublicPort() > 0 ? config.getPublicPort() : port();
    }

    @Override
    public String name() {
        return "主动安全附件服务";
    }

    @Override
    protected void doStart() throws InterruptedException {
        server.start();
        log.info("主动安全附件服务端口 {}，下发给终端的端口 {}，空闲超时 {} 秒", port(), publicPort(), config.getIdleSeconds());
    }

    @Override
    protected void doStop() {
        server.stop();
    }
}

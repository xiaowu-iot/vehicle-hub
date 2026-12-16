package io.github.xiaowuiot.vehicle.access.energy;

import io.github.xiaowuiot.vehicle.access.support.ProxyProtocols;

import io.github.xiaowuiot.protocol.codec.session.SessionManager;
import io.github.xiaowuiot.protocol.gb32960.server.Gb32960Server;
import io.github.xiaowuiot.vehicle.access.AccessProperties;
import io.github.xiaowuiot.vehicle.access.metrics.AccessMetrics;
import io.github.xiaowuiot.vehicle.access.support.ManagedServer;
import lombok.extern.slf4j.Slf4j;

import java.time.Clock;

/**
 * GB/T 32960 / HJ 1239 / HJ 1322 接入服务：协议库的 {@link Gb32960Server}（切包、BCC 校验、登入建会话、应答），
 * 加上本模块的 {@link EnergyFrameTap}（原始报文、计数、没登入的车辆建会话）和 {@link EnergyUplinkHandler}（事件）。
 * 每个标准各起一个实例、各占一个端口。
 * <pre>
 * 切包 → 帧编码 → [帧旁路] → 协议库 Handler → EnergyUplinkHandler
 * </pre>
 */
@Slf4j
public class EnergyAccessServer extends ManagedServer {

    /** 协议库流水线里业务 Handler 的名字，见 {@code Gb32960Server.Builder#pipelineCustomizer}。 */
    static final String BUSINESS_HANDLER = "handler";

    private final EnergyDialect dialect;
    private final AccessProperties.Energy config;
    private final Gb32960Server server;

    /**
     * @param beijingClock 校时应答用的时钟（平台业务时区，标准规定北京时间）
     */
    public EnergyAccessServer(EnergyDialect dialect, AccessProperties.Energy config, SessionManager sessions,
                              EnergyFrameTap tap, EnergyUplinkHandler uplink, AccessMetrics metrics,
                              Clock beijingClock) {
        this.dialect = dialect;
        this.config = config;
        this.server = Gb32960Server.builder()
                .dialect(dialect.serverDialect())
                .port(config.getPort())
                .bindAddress(config.getBindAddress())
                .idleSeconds(config.getIdleSeconds())
                .workerThreads(config.getWorkerThreads())
                .connectionLimits(config.getMaxConnections(), config.getMaxConnectionsPerIp())
                // 所有接入服务共用一个会话管理器，停服时协议库只关本协议的连接
                .sessions(sessions)
                // 这几个标准没有鉴权，按 VIN（HJ 1322 是 MEIN）对应车辆档案；不在档案里的也接进来，由平台决定怎么展示
                .loginFilter((vin, frame) -> true)
                // 没登入就发数据的车辆由帧旁路建会话，协议库不拒绝
                .requireLogin(false)
                .clock(beijingClock)
                // 原始报文由帧旁路记进 InMemoryRawMessageLog，关掉协议库自带的那一份
                .rawRecording(false)
                .listener(uplink)
                .pipelineCustomizer(pipeline -> pipeline.addBefore(BUSINESS_HANDLER, EnergyFrameTap.NAME, tap))
                .build();
        // 前面有负载均衡做 TLS 卸载时，从 PROXY 头拿设备真实地址（默认关闭）
        server.getTcpServer().setProxyProtocol(ProxyProtocols.of(config.getProxyProtocol()));
        metrics.bindServer(dialect.protocol().sessionName(), server.getTcpServer());
    }

    /** 实际监听的端口（配置成 0 时由系统分配，启动后才知道）。 */
    public int port() {
        return server.getPort();
    }

    @Override
    public String name() {
        return dialect.serverName();
    }

    @Override
    protected void doStart() throws InterruptedException {
        server.start();
        log.info("{}端口 {}，空闲超时 {} 秒", dialect.serverName(), port(), config.getIdleSeconds());
    }

    @Override
    protected void doStop() {
        // 协议库的顺序：先关监听，再关闭本协议的全部会话，最后关闭线程池
        server.stop();
    }

    /** 测试用：协议库的服务（流水线装配）。 */
    Gb32960Server delegate() {
        return server;
    }
}

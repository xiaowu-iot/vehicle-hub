package io.github.xiaowuiot.vehicle.access.jt808;

import io.github.xiaowuiot.vehicle.access.support.ProxyProtocols;

import io.github.xiaowuiot.protocol.adas.ActiveSafetyExtension;
import io.github.xiaowuiot.protocol.codec.session.SessionManager;
import io.github.xiaowuiot.protocol.jt1078.Jt1078Extension;
import io.github.xiaowuiot.protocol.jt808.server.Jt808CommandSender;
import io.github.xiaowuiot.protocol.jt808.server.Jt808Server;
import io.github.xiaowuiot.vehicle.access.AccessProperties;
import io.github.xiaowuiot.vehicle.access.command.ParameterTypes;
import io.github.xiaowuiot.vehicle.access.metrics.AccessMetrics;
import io.github.xiaowuiot.vehicle.access.support.ManagedServer;
import io.netty.channel.ChannelPipeline;
import lombok.extern.slf4j.Slf4j;

/**
 * 808 接入服务：协议库的 {@link Jt808Server}，加上本模块的两个旁路（帧级、消息级），通过协议库的
 * {@code pipelineCustomizer} 在每条连接装配流水线时插入。
 * <pre>
 * 切帧 → 帧编码 → [帧旁路] → 消息解码 → 消息编码 → [消息旁路] → 业务 Handler
 * </pre>
 * 另外两项协议库选项：
 * <ul>
 *   <li>{@code notifyResponses}：终端应答（0x0201 位置查询应答等）匹配完等待中的指令后也交给 {@link Jt808UplinkHandler}，
 *       应答里的位置照样进轨迹；</li>
 *   <li>{@code rawRecording(false)}：原始报文由帧旁路记进 {@code InMemoryRawMessageLog}（容量可配、可抓包），
 *       关掉协议库自带的那一份，同一帧不在内存里存两遍。</li>
 * </ul>
 */
@Slf4j
public class Jt808AccessServer extends ManagedServer {

    /** 协议库流水线里的 Handler 名字，见 {@code Jt808Server.Builder#pipelineCustomizer}。 */
    static final String FRAME_ENCODER = "jt808FrameEncoder";
    static final String BUSINESS_HANDLER = "handler";

    private final Jt808Server server;
    private final AccessProperties.Jt808 config;

    public Jt808AccessServer(AccessProperties.Jt808 config, SessionManager sessions, Jt808AuthAdapter auth,
                             Jt808UplinkHandler uplink, Jt808FrameTap frameTap, Jt808MessageTap messageTap,
                             AccessMetrics metrics) {
        this.config = config;
        // 0x64~0x67 主动安全报警附加信息、1078 信令的消息体和应答匹配都要先登记到协议库：
        // 登记会改变 0x0200 附加信息的解析结果，协议库不替使用方做这个决定；2019 版新增的字符串参数同理
        ActiveSafetyExtension.register();
        Jt1078Extension.register();
        ParameterTypes.register();
        this.server = Jt808Server.builder()
                .port(config.getPort())
                .bindAddress(config.getBindAddress())
                .idleSeconds(config.getIdleSeconds())
                .workerThreads(config.getWorkerThreads())
                .authTimeoutSeconds(config.getAuthTimeoutSeconds())
                .connectionLimits(config.getMaxConnections(), config.getMaxConnectionsPerIp())
                .sessions(sessions)
                .authService(auth)
                .listener(uplink)
                .notifyResponses(true)
                .rawRecording(false)
                .pipelineCustomizer(pipeline -> installTaps(pipeline, frameTap, messageTap))
                .build();
        server.getCommandSender().setUploadFlowControl(config.getUploadWindow(), config.getUploadAckTimeout().toMillis());
        // 前面有负载均衡做 TLS 卸载时，从 PROXY 头拿设备真实地址（默认关闭）
        server.getTcpServer().setProxyProtocol(ProxyProtocols.of(config.getProxyProtocol()));
        metrics.bindServer("jt808", server.getTcpServer());
    }

    /** 两个旁路都无状态、标了 {@code @Sharable}，所有连接共用一个实例。 */
    static void installTaps(ChannelPipeline pipeline, Jt808FrameTap frameTap, Jt808MessageTap messageTap) {
        pipeline.addAfter(FRAME_ENCODER, Jt808FrameTap.NAME, frameTap)
                .addBefore(BUSINESS_HANDLER, Jt808MessageTap.NAME, messageTap);
    }

    public Jt808CommandSender commandSender() {
        return server.getCommandSender();
    }

    /** 实际监听的端口（配置成 0 时由系统分配，启动后才知道）。 */
    public int port() {
        return server.getPort();
    }

    @Override
    public String name() {
        return "808 接入服务";
    }

    @Override
    protected void doStart() throws InterruptedException {
        server.start();
        log.info("808 接入服务端口 {}，空闲超时 {} 秒，鉴权超时 {} 秒", port(), config.getIdleSeconds(),
                config.getAuthTimeoutSeconds());
    }

    @Override
    protected void doStop() {
        // 协议库的顺序：先关监听不再接收新连接，再关闭本协议的全部会话，最后关闭线程池
        server.stop();
    }

    /** 测试用：协议库的服务（流水线装配、网络层统计）。 */
    Jt808Server delegate() {
        return server;
    }
}

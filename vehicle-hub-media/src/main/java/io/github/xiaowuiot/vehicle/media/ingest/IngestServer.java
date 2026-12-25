package io.github.xiaowuiot.vehicle.media.ingest;

import io.github.xiaowuiot.protocol.codec.proxy.ProxyProtocol;
import io.github.xiaowuiot.protocol.codec.util.NettyFutures;
import io.github.xiaowuiot.protocol.jt1078.Jt1078PacketDecoder;
import io.github.xiaowuiot.vehicle.media.stream.IngestRoute;
import io.github.xiaowuiot.vehicle.media.stream.MediaEndpoint;
import io.github.xiaowuiot.vehicle.media.stream.StreamManager;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.WriteBufferWaterMark;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.timeout.IdleStateHandler;
import io.netty.util.concurrent.DefaultThreadFactory;
import lombok.extern.slf4j.Slf4j;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;

/**
 * 1078 收流服务（Netty）。只收流，不提供 HTTP：播放走 Web 端口（Spring MVC），开箱只需要开放 Web 端口和收流端口。
 * <p>
 * 没有直接用协议库的 {@code MediaServer}（它现在可以不起 HTTP 端口、自定义流标识了），因为流的归属和生命周期不一样：
 * <ul>
 *   <li>{@code MediaServer} 按流标识认领推流，实时和回放只能靠端口区分；这里由 {@link StreamManager} 按「哪一路在等推流」认领，
 *       实时、回放、对讲默认共用一个收流端口，一条连接推多个通道时按通道分别认领；</li>
 *   <li>{@code MediaServer} 自带 {@code StreamHub} 管观看者和空闲关流；平台的流还有开流指令、阶段、名额、0x9102 / 0x9202 停推，
 *       都在 {@link StreamManager} 里，套两层生命周期反而要互相同步。</li>
 * </ul>
 * 所以只复用协议库的切包、重组、封装、分发组件（{@link Jt1078PacketDecoder}、{@code FrameAssembler}、{@code MediaStream}）。
 * 启停的等待用 {@link NettyFutures}：Netty 的 {@code sync()} 内部是 {@code Object.wait}，在虚拟线程上会钉住载体线程。
 */
@Slf4j
public class IngestServer {

    /**
     * @param port         收流端口，0 表示随机（测试用）
     * @param playbackPort 回放单独端口，0 表示和实时共用
     * @param simLength    SIM 卡号字节数，0 自动识别
     */
    /**
     * @param proxyProtocol 前面有负载均衡做 TLS 卸载时的 PROXY 协议设置，null 表示关闭
     * @param playbackPacing 回放按录像时间收流
     */
    public record Settings(String bindAddress, int port, int playbackPort, int simLength, Duration readTimeout,
                           ProxyProtocol proxyProtocol, boolean playbackPacing) {
        public Settings(String bindAddress, int port, int playbackPort, int simLength, Duration readTimeout) {
            this(bindAddress, port, playbackPort, simLength, readTimeout, null, true);
        }
    }

    private final StreamManager manager;
    private final MediaEndpoint endpoint;
    private final Settings settings;
    private final LongAdder bytesIn = new LongAdder();
    private EventLoopGroup boss;
    private EventLoopGroup workers;
    private Channel liveChannel;
    private Channel playbackChannel;

    public IngestServer(StreamManager manager, MediaEndpoint endpoint, Settings settings) {
        this.manager = manager;
        this.endpoint = endpoint;
        this.settings = settings;
    }

    public void start() throws InterruptedException {
        boss = new MultiThreadIoEventLoopGroup(1, new DefaultThreadFactory("vh-media-boss"), NioIoHandler.newFactory());
        workers = new MultiThreadIoEventLoopGroup(0, new DefaultThreadFactory("vh-media-io"), NioIoHandler.newFactory());
        boolean separatePlayback = settings.playbackPort() > 0;
        liveChannel = bind(settings.port(), separatePlayback ? IngestRoute.LIVE_ONLY : IngestRoute.SHARED);
        if (separatePlayback) {
            playbackChannel = bind(settings.playbackPort(), IngestRoute.PLAYBACK_ONLY);
        }
        endpoint.bound(livePort(), playbackPort());
        log.info("1078 收流服务已启动：端口 {}{}，下发给终端的地址 {}:{}", livePort(),
                separatePlayback ? "，回放端口 " + playbackPort() : "（实时、回放、对讲共用）",
                endpoint.host(), endpoint.livePort());
        if (settings.proxyProtocol() != null) {
            log.info("1078 收流服务：{}", settings.proxyProtocol().describe());
        }
    }

    private Channel bind(int port, IngestRoute route) throws InterruptedException {
        long idle = settings.readTimeout().toMillis();
        ServerBootstrap b = new ServerBootstrap().group(boss, workers).channel(NioServerSocketChannel.class)
                .option(ChannelOption.SO_BACKLOG, 1024)
                .childOption(ChannelOption.SO_RCVBUF, 256 * 1024)
                .childOption(ChannelOption.TCP_NODELAY, true)
                // 下行只有对讲的声音，写缓冲很小就够；超过高水位说明终端收不动，对讲包直接丢
                .childOption(ChannelOption.WRITE_BUFFER_WATER_MARK, new WriteBufferWaterMark(32 * 1024, 128 * 1024))
                .childHandler(new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel ch) {
                        ch.pipeline()
                                .addLast("idle", new IdleStateHandler(idle, 0, 0, TimeUnit.MILLISECONDS))
                                .addLast("decoder", new Jt1078PacketDecoder(settings.simLength()))
                                .addLast("ingest", new IngestHandler(manager, route, bytesIn,
                                        settings.playbackPacing()));
                        if (settings.proxyProtocol() != null) {
                            // 放在最前面：PROXY 头解析完才往后放行，推流连接的地址是设备真实地址
                            settings.proxyProtocol().install(ch.pipeline());
                        }
                    }
                });
        InetSocketAddress address = settings.bindAddress() == null || settings.bindAddress().isBlank()
                ? new InetSocketAddress(port) : new InetSocketAddress(settings.bindAddress(), port);
        ChannelFuture bind = b.bind(address);
        NettyFutures.sync(bind);
        return bind.channel();
    }

    public void stop() {
        for (Channel c : new Channel[]{liveChannel, playbackChannel}) {
            if (c != null) {
                NettyFutures.awaitUninterruptibly(c.close());
            }
        }
        if (workers != null) {
            NettyFutures.awaitUninterruptibly(workers.shutdownGracefully(0, 2, TimeUnit.SECONDS));
            NettyFutures.awaitUninterruptibly(boss.shutdownGracefully(0, 2, TimeUnit.SECONDS));
        }
        log.info("1078 收流服务已停止");
    }

    public int livePort() {
        return liveChannel == null ? 0 : ((InetSocketAddress) liveChannel.localAddress()).getPort();
    }

    /** 没有单独的回放端口时返回 0。 */
    public int playbackPort() {
        return playbackChannel == null ? 0 : ((InetSocketAddress) playbackChannel.localAddress()).getPort();
    }

    /** 收到的字节总数（含包头），用于入流带宽指标。 */
    public long bytesIn() {
        return bytesIn.sum();
    }
}

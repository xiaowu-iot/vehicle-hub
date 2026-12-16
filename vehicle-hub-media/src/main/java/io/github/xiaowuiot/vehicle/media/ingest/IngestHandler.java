package io.github.xiaowuiot.vehicle.media.ingest;

import io.github.xiaowuiot.protocol.codec.proxy.RealAddress;

import io.github.xiaowuiot.protocol.jt1078.FrameAssembler;
import io.github.xiaowuiot.protocol.jt1078.Jt1078Packet;
import io.github.xiaowuiot.vehicle.media.stream.IngestRoute;
import io.github.xiaowuiot.vehicle.media.stream.StreamManager;
import io.github.xiaowuiot.vehicle.media.stream.StreamSession;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.timeout.IdleStateEvent;
import io.netty.util.collection.IntObjectHashMap;
import io.netty.util.collection.IntObjectMap;
import lombok.extern.slf4j.Slf4j;

import java.util.BitSet;
import java.util.Optional;
import java.util.concurrent.atomic.LongAdder;

/**
 * 一条推流连接。有的终端一条连接推所有通道，所以按通道分别认领、分别重组。
 * <p>
 * 跑在 Netty IO 线程上：每个包只做一次按通道号的查表（{@link IntObjectMap}，不装箱）、重组、交给协议库封装分发，
 * 不加锁、不做 IO。认领（每个通道只发生一次）才会碰 {@link StreamManager} 的锁。
 */
@Slf4j
final class IngestHandler extends SimpleChannelInboundHandler<Jt1078Packet> {

    private final StreamManager manager;
    private final IngestRoute route;
    private final LongAdder bytesIn;
    private final IntObjectMap<Binding> bindings = new IntObjectHashMap<>(4);
    /** 没登记过的通道：同一连接上别的通道是平台请求过的，只丢这个通道的数据，不断连接 */
    private final BitSet rejected = new BitSet(256);
    private long badFrames;

    private record Binding(StreamSession session, ChannelPublisher publisher, FrameAssembler assembler) {
    }

    IngestHandler(StreamManager manager, IngestRoute route, LongAdder bytesIn) {
        this.manager = manager;
        this.route = route;
        this.bytesIn = bytesIn;
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, Jt1078Packet p) {
        bytesIn.add(p.body.length + Jt1078Packet.headerLength(p.sim.length() / 2, p.dataType));
        Binding b = bindings.get(p.channel);
        if (b == null) {
            if (rejected.get(p.channel) || (b = bind(ctx, p)) == null) {
                return;
            }
        } else if (b.session().closed()) {
            // 流已关闭（没人看了、被新请求替换）终端还在推：断开，终端就停了
            bindings.remove(p.channel);
            if (bindings.isEmpty()) {
                ctx.close();
            } else {
                rejected.set(p.channel);
            }
            return;
        }
        FrameAssembler.Frame frame = b.assembler().add(p);
        if (frame == null) {
            return;
        }
        try {
            b.session().media().onFrame(frame);
        } catch (RuntimeException e) {
            // 一帧坏数据（参数集残缺等）不值得断开整条连接，丢掉等下一帧
            if (badFrames++ % 100 == 0) {
                log.warn("{} 封装失败，已丢弃 {} 帧：{}", b.session().id(), badFrames, e.toString());
            }
        }
    }

    private Binding bind(ChannelHandlerContext ctx, Jt1078Packet p) {
        ChannelPublisher publisher = new ChannelPublisher(ctx.channel(), p.sim, p.channel, this::unbind);
        Optional<StreamSession> session = manager.claim(p.sim, p.channel, route, publisher);
        if (session.isEmpty()) {
            // 同一次读到的后续包还会进来：记下拒绝，不再重复认领和打日志
            rejected.set(p.channel);
            if (bindings.isEmpty()) {
                log.warn("{} 推流 {} 通道 {} 没有经过平台请求，断开", RealAddress.of(ctx.channel()), p.sim, p.channel);
                ctx.close();
            } else {
                log.warn("{} 推流 {} 通道 {} 没有经过平台请求，丢弃这个通道", RealAddress.of(ctx.channel()), p.sim, p.channel);
            }
            return null;
        }
        Binding b = new Binding(session.get(), publisher, new FrameAssembler());
        bindings.put(p.channel, b);
        return b;
    }

    /**
     * 一路流被关掉（没人看、被替换、被新连接顶替）时由 {@link ChannelPublisher#kick} 在 IO 线程上调用：
     * 只解绑这个通道，连接上没有别的通道在推了才断开。之后这个通道再来的包重新认领，认领不到就丢弃。
     */
    private void unbind(ChannelPublisher publisher) {
        Binding b = bindings.get(publisher.logicalChannel());
        if (b != null && b.publisher() == publisher) {
            bindings.remove(publisher.logicalChannel());
        }
        if (bindings.isEmpty()) {
            publisher.channel().close();
        }
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) {
        for (Binding b : bindings.values()) {
            manager.publisherGone(b.session(), b.publisher());
            if (b.assembler().dropped() > 0) {
                log.info("{} 推流结束，因丢包丢弃 {} 帧", b.session().id(), b.assembler().dropped());
            }
        }
        bindings.clear();
        ctx.fireChannelInactive();
    }

    @Override
    public void userEventTriggered(ChannelHandlerContext ctx, Object evt) {
        if (evt instanceof IdleStateEvent) {
            log.info("{} 推流连接长时间没有数据，断开", RealAddress.of(ctx.channel()));
            ctx.close();
        } else {
            ctx.fireUserEventTriggered(evt);
        }
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        log.warn("{} 推流连接异常：{}", RealAddress.of(ctx.channel()), cause.toString());
        ctx.close();
    }
}

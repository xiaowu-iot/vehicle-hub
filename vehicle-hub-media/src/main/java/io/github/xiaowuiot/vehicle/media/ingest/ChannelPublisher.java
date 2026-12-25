package io.github.xiaowuiot.vehicle.media.ingest;

import io.github.xiaowuiot.protocol.codec.proxy.RealAddress;

import io.github.xiaowuiot.protocol.jt1078.Jt1078Packet;
import io.github.xiaowuiot.vehicle.media.stream.PlaybackPace;
import io.github.xiaowuiot.vehicle.media.stream.Publisher;
import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * 推流连接上的一个通道。对讲下行的声音按 1078 RTP 包（原子包、M 位置 1）从同一条连接写回终端。
 */
final class ChannelPublisher implements Publisher {

    private final Channel channel;
    private final String sim;
    private final int simLength;
    private final int logicalChannel;
    private final Consumer<ChannelPublisher> onKick;
    private final BiConsumer<ChannelPublisher, PlaybackPace> onPace;
    private final AtomicInteger seq = new AtomicInteger();

    /**
     * @param sim    推流包里的 SIM 卡号（BCD 原样），下行包按同样的长度写回，终端才认
     * @param onKick 被踢时在连接的 IO 线程上执行：解绑这个通道，连接上没有别的通道了才断开
     * @param onPace 切换回放收流快慢时在连接的 IO 线程上执行
     */
    ChannelPublisher(Channel channel, String sim, int logicalChannel, Consumer<ChannelPublisher> onKick,
                     BiConsumer<ChannelPublisher, PlaybackPace> onPace) {
        this.channel = channel;
        this.sim = sim;
        this.simLength = sim.length() / 2;
        this.logicalChannel = logicalChannel;
        this.onKick = onKick;
        this.onPace = onPace;
    }

    int logicalChannel() {
        return logicalChannel;
    }

    Channel channel() {
        return channel;
    }

    @Override
    public String remoteAddress() {
        return String.valueOf(RealAddress.of(channel));
    }

    @Override
    public boolean sendAudio(int payloadType, byte[] payload) {
        // 写不动说明终端那边网络跟不上：对讲要的是实时，宁可丢也不攒
        if (!channel.isActive() || !channel.isWritable()) {
            return false;
        }
        Jt1078Packet p = new Jt1078Packet(payloadType, true, seq.getAndIncrement() & 0xFFFF, sim, logicalChannel,
                Jt1078Packet.TYPE_AUDIO, Jt1078Packet.ATOMIC, System.currentTimeMillis(), 0, 0, payload);
        ByteBuf buf = channel.alloc().buffer(Jt1078Packet.headerLength(simLength, Jt1078Packet.TYPE_AUDIO) + payload.length);
        p.encode(buf, simLength);
        channel.writeAndFlush(buf, channel.voidPromise());
        return true;
    }

    @Override
    public void pace(PlaybackPace pace) {
        channel.eventLoop().execute(() -> onPace.accept(this, pace));
    }

    /**
     * 一条连接可能推着好几个通道：关掉的只是其中一路流（没人看了、被替换），不能把整条连接断开，
     * 否则别的通道正在看的画面也跟着断。
     */
    @Override
    public void kick(String reason) {
        if (channel.eventLoop().inEventLoop()) {
            onKick.accept(this);
        } else {
            channel.eventLoop().execute(() -> onKick.accept(this));
        }
    }

    @Override
    public String toString() {
        return remoteAddress() + "#" + logicalChannel;
    }
}

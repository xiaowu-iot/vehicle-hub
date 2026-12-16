package io.github.xiaowuiot.vehicle.integration.jt809.codec;

import io.github.xiaowuiot.protocol.codec.proxy.RealAddress;

import io.github.xiaowuiot.protocol.codec.util.Checksums;
import io.github.xiaowuiot.protocol.jt809.Jt809Config;
import io.github.xiaowuiot.protocol.jt809.Jt809Message;
import io.github.xiaowuiot.protocol.jt809.codec.Jt809Codecs;
import io.github.xiaowuiot.protocol.jt809.codec.Jt809Crypto;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPipeline;
import io.netty.handler.codec.MessageToByteEncoder;
import io.netty.handler.codec.MessageToMessageDecoder;
import io.netty.util.AttributeKey;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.function.LongFunction;

/**
 * 上级平台端的 809 编解码：一个端口接多个下级平台，每个下级的加密参数、版本不一样。
 * <p>
 * 协议库的 {@code Jt809Codecs} 一条连接只认一套配置；这里在第一帧时按数据头里的接入码找到这个下级平台的配置，
 * 记在连接上，之后这条连接只接受这个接入码（防止一条连接冒充多个平台）。
 * 切帧、反转义、消息体解析复用协议库，只是把「选配置」这一步换掉。
 */
@Slf4j
public final class MultiPlatformCodec {

    /** 这条连接所属下级平台的配置，第一帧解出来后设置。 */
    public static final AttributeKey<Jt809Config> CONFIG = AttributeKey.valueOf("vh.jt809.config");
    /** 第一帧的接入码不认识时，用来回 0x1002（接入码不正确）的明文配置。 */
    public static final AttributeKey<Long> UNKNOWN_ACCESS_CODE = AttributeKey.valueOf("vh.jt809.unknownAccessCode");

    private MultiPlatformCodec() {
    }

    /**
     * @param resolver 按接入码找下级平台配置，找不到返回 null
     */
    public static void addTo(ChannelPipeline pipeline, LongFunction<Jt809Config> resolver) {
        pipeline.addLast("jt809FrameDecoder", new Jt809Codecs.FrameDecoder())
                .addLast("jt809Decoder", new Decoder(resolver))
                .addLast("jt809Encoder", new Encoder());
    }

    static final class Decoder extends MessageToMessageDecoder<ByteBuf> {

        private static final int ACCESS_CODE_OFFSET = 10;
        private final LongFunction<Jt809Config> resolver;

        Decoder(LongFunction<Jt809Config> resolver) {
            this.resolver = resolver;
        }

        @Override
        protected void decode(ChannelHandlerContext ctx, ByteBuf frame, List<Object> out) {
            int start = frame.readerIndex();
            int n = frame.readableBytes();
            if (n < Jt809Codecs.HEADER_LENGTH + 2) {
                return;
            }
            long accessCode = frame.getUnsignedInt(start + ACCESS_CODE_OFFSET);
            Jt809Config config = ctx.channel().attr(CONFIG).get();
            if (config == null) {
                config = resolver.apply(accessCode);
                if (config == null) {
                    ctx.channel().attr(UNKNOWN_ACCESS_CODE).set(accessCode);
                    // 不认识的接入码：交给业务处理器回「接入码不正确」再断开
                    out.add(new Jt809Message(-1, frame.getUnsignedInt(start + 4), null));
                    return;
                }
                ctx.channel().attr(CONFIG).set(config);
            } else if (accessCode != config.getAccessCode()) {
                log.warn("809 连接 {} 接入码从 {} 变成 {}，断开", RealAddress.of(ctx.channel()), config.getAccessCode(), accessCode);
                ctx.close();
                return;
            }
            int headerLength = config.headerLength();
            if (n < headerLength + 2) {
                return;
            }
            int expectedCrc = frame.getUnsignedShort(start + n - 2);
            if (expectedCrc != Checksums.crc16CcittFalse(frame, start, n - 2)) {
                log.debug("809 连接 {} CRC 不对，丢弃一帧", RealAddress.of(ctx.channel()));
                return;
            }
            long length = frame.readUnsignedInt();
            if (length != n + 2) {
                log.debug("809 连接 {} 数据长度不符，丢弃一帧", RealAddress.of(ctx.channel()));
                return;
            }
            long sn = frame.readUnsignedInt();
            int msgId = frame.readUnsignedShort();
            frame.skipBytes(4 + 3);
            int encryptFlag = frame.readUnsignedByte();
            long key = frame.readUnsignedInt();
            long timestamp = config.isV2019() ? frame.readLong() : 0;
            byte[] body = ByteBufUtil.getBytes(frame, frame.readerIndex(), n - headerLength - 2);
            if (encryptFlag == 1) {
                Jt809Crypto.apply(body, key, config.getM1(), config.getIa1(), config.getIc1());
            }
            try {
                Jt809Message msg = new Jt809Message(msgId, sn, Jt809Codecs.Decoder.decodeBody(msgId, Unpooled.wrappedBuffer(body)));
                msg.setAccessCode(accessCode);
                msg.setTimestamp(timestamp);
                out.add(msg);
            } catch (RuntimeException e) {
                log.warn("809 连接 {} 数据体解析失败 0x{}", RealAddress.of(ctx.channel()), Integer.toHexString(msgId), e);
            }
        }
    }

    static final class Encoder extends MessageToByteEncoder<Jt809Message> {
        @Override
        protected void encode(ChannelHandlerContext ctx, Jt809Message msg, ByteBuf out) {
            Jt809Config config = ctx.channel().attr(CONFIG).get();
            if (config == null) {
                Long code = ctx.channel().attr(UNKNOWN_ACCESS_CODE).get();
                config = new Jt809Config(code == null ? 0 : code, false, 0, 0, 0);
            }
            Jt809Codecs.Encoder.encode(msg, config, out);
        }
    }
}

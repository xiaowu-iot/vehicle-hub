package io.github.xiaowuiot.vehicle.media.talk;

import io.github.xiaowuiot.vehicle.media.play.ChunkPump;
import io.github.xiaowuiot.vehicle.media.stream.Publisher;
import io.github.xiaowuiot.vehicle.media.stream.StreamId;
import io.github.xiaowuiot.vehicle.media.stream.StreamManager;
import io.github.xiaowuiot.vehicle.media.stream.StreamSession;
import io.github.xiaowuiot.vehicle.media.stream.ViewerLease;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * 一个浏览器的对讲连接。
 * <pre>
 * 浏览器麦克风 ─PCM 16 位 8000Hz─▶ 攒够 40ms（640 字节）─▶ 编码 ─▶ 1078 音频包 ─▶ 终端（同一条推流连接）
 * 浏览器喇叭   ◀─WebSocket 二进制（1 字节类型 + 3 字节长度 + 数据，一条消息一块）─◀ 终端上行声音（协议库解成 PCM）
 * </pre>
 * 帧切太碎终端播放会卡，所以固定 40ms 一帧。上行由 WebSocket 容器按会话顺序回调，不需要同步；
 * 下行走 {@link ChunkPump}，终端声音来得再快也不会阻塞收流线程。
 */
@Slf4j
final class TalkPeer {

    static final int FRAME_BYTES = 640;

    private final WebSocketSession ws;
    private final StreamId stream;
    private final TalkCodec configured;
    private final boolean hisiHeader;
    private final byte[] pending = new byte[FRAME_BYTES];
    private int filled;
    private ViewerLease lease;
    private ChunkPump downlink;
    private TalkCodec active;
    private TalkCodec.Encoder encoder;
    private long sent;
    private long dropped;

    TalkPeer(WebSocketSession ws, StreamId stream, TalkCodec codec, boolean hisiHeader) {
        this.ws = ws;
        this.stream = stream;
        this.configured = codec;
        this.hisiHeader = hisiHeader;
    }

    /** 登记成这路流的观看者（算人数）和声音收听者。流不存在、人数已满时抛 BizException。 */
    void start(StreamManager streams, long bufferBytes) {
        downlink = new ChunkPump("talk " + stream + " " + ws.getRemoteAddress(), new WsSink(ws), bufferBytes, false);
        lease = streams.attachTalker(stream, downlink);
        downlink.start(lease::close);
        log.info("{} 开始对讲 {}", ws.getRemoteAddress(), stream);
    }

    /** 浏览器发来的一段 PCM（可能是一条消息的一部分），攒够一帧就发给终端。 */
    void onPcm(ByteBuffer data) {
        while (data.hasRemaining()) {
            int n = Math.min(FRAME_BYTES - filled, data.remaining());
            data.get(pending, filled, n);
            filled += n;
            if (filled == FRAME_BYTES) {
                sendFrame();
                filled = 0;
            }
        }
    }

    private void sendFrame() {
        StreamSession session = lease.session();
        Publisher publisher = session.publisher().orElse(null);
        if (publisher == null) {
            // 终端还没接通（或正在重连）：丢掉，对讲只要实时
            dropped++;
            return;
        }
        TalkCodec codec = configured.resolve(session.media().audioPayload());
        if (codec != active) {
            active = codec;
            encoder = codec.newEncoder();
        }
        byte[] payload = encoder.encode(pending);
        if (!publisher.sendAudio(codec.payloadType(), hisiHeader ? withHisiHeader(payload) : payload)) {
            dropped++;
        } else {
            sent++;
        }
    }

    /** 海思头：00 01 （数据长度 / 2）00，多数海思方案的终端要求带。 */
    static byte[] withHisiHeader(byte[] payload) {
        byte[] out = new byte[4 + payload.length];
        out[1] = 1;
        out[2] = (byte) (payload.length / 2);
        System.arraycopy(payload, 0, out, 4, payload.length);
        return out;
    }

    void stop() {
        if (downlink != null) {
            downlink.close();
        }
        if (lease != null) {
            lease.close();
        }
        log.info("{} 结束对讲 {}，发给终端 {} 帧，丢弃 {} 帧", ws.getRemoteAddress(), stream, sent, dropped);
    }

    /** 下行写 WebSocket。在 ChunkPump 的虚拟线程上执行，阻塞无妨；流关闭时由它关掉 WebSocket。 */
    private record WsSink(WebSocketSession ws) implements ChunkPump.ChunkSink {
        @Override
        public void write(byte[] data) throws IOException {
            ws.sendMessage(new BinaryMessage(data));
        }

        @Override
        public void close() {
            if (ws.isOpen()) {
                try {
                    ws.close(CloseStatus.GOING_AWAY.withReason("stream closed"));
                } catch (IOException ignored) {
                    // 已经断了
                }
            }
        }
    }
}

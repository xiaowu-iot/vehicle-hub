package io.github.xiaowuiot.vehicle.core.video;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * 把一路 1078 实时视频按 GB/T 28181 的 PS/RTP 推给指定地址（SPI），由媒体模块实现（经 ZLMediaKit），国标级联点播时调用。
 * <p>
 * 同一路 1078 流（终端 + 通道）不管被几个上级、点播几次都只开一次；每次 {@link #start} 是一个独立的发送端，
 * {@link #stop} 掉最后一个、平台里也没人看时，宽限期后给终端下发 0x9102。
 */
public interface CascadeMedia {

    /** 推流方式，站在本平台看 */
    enum Transport {
        /** RTP over UDP */
        UDP,
        /** TCP，本平台主动连到对方（对方 SDP 里是 a=setup:passive） */
        TCP_CONNECT,
        /** TCP，本平台监听，对方连上来（对方 SDP 里是 a=setup:active） */
        TCP_LISTEN
    }

    /**
     * @param subStream 用子码流
     * @param dstIp     对方收流地址（TCP_LISTEN 时没有用）
     * @param dstPort   对方收流端口（TCP_LISTEN 时没有用）
     * @param ssrc      对方要求的 SSRC（十进制）
     * @param owner     谁在用（日志、页面展示），比如「上级名称 / 通道编码」
     */
    record SendRequest(String terminalId, int channel, boolean subStream, String dstIp, int dstPort, String ssrc,
                       Transport transport, String owner) {

        public SendRequest {
            Objects.requireNonNull(terminalId, "terminalId");
            Objects.requireNonNull(ssrc, "ssrc");
            Objects.requireNonNull(transport, "transport");
            if (channel < 1 || channel > 255) {
                throw new IllegalArgumentException("channel: " + channel);
            }
        }
    }

    /**
     * 一个已经开始推的发送端。
     *
     * @param id        停推用
     * @param localIp   本平台发流的地址（写进应答 SDP）
     * @param localPort 本平台发流的端口；TCP_LISTEN 时是监听端口
     */
    record SendSession(String id, String localIp, int localPort) {
    }

    /** 页面展示用 */
    record SendView(String id, String terminalId, int channel, String owner, String transport, String dst,
                    String ssrc, int localPort, Instant since) {
    }

    /**
     * 开始推：没开流的先让终端开流，等流到了流媒体服务器上再开发送端。阻塞的部分在实现自己的线程里做。
     * 失败时 future 以 {@link BizException} 失败：终端不在线 {@code DEVICE_OFFLINE}、终端没推流 / 超时
     * {@code COMMAND_TIMEOUT}、没配流媒体服务器 {@code UNAVAILABLE}、其他。
     *
     * @param onEnded 发送端因为别的原因结束（终端掉线、流断开）时回调，参数是原因；{@link #stop} 掉的不回调
     */
    CompletableFuture<SendSession> start(SendRequest request, Consumer<String> onEnded);

    /** 停推；已经结束的直接返回。 */
    void stop(String sessionId);

    List<SendView> sessions();

    /** 没有媒体角色时 */
    CascadeMedia NONE = new CascadeMedia() {
        @Override
        public CompletableFuture<SendSession> start(SendRequest request, Consumer<String> onEnded) {
            return CompletableFuture.failedFuture(new BizException(CommonError.UNAVAILABLE));
        }

        @Override
        public void stop(String sessionId) {
        }

        @Override
        public List<SendView> sessions() {
            return List.of();
        }
    };
}

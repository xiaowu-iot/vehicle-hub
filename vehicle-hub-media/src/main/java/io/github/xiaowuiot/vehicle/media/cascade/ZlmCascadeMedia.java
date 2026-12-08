package io.github.xiaowuiot.vehicle.media.cascade;

import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.video.CascadeMedia;
import io.github.xiaowuiot.vehicle.media.MediaError;
import io.github.xiaowuiot.vehicle.media.forward.ForwardManager;
import io.github.xiaowuiot.vehicle.media.forward.ForwardSettings;
import io.github.xiaowuiot.vehicle.media.forward.ForwardUrls;
import io.github.xiaowuiot.vehicle.media.forward.ZlmClient;
import io.github.xiaowuiot.vehicle.media.stream.StreamId;
import io.github.xiaowuiot.vehicle.media.stream.StreamSession;
import io.github.xiaowuiot.vehicle.media.stream.StreamType;
import lombok.extern.slf4j.Slf4j;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 国标级联的推流：1078 流经视频转发同一条链路（RTMP）进 ZLMediaKit，再由 ZLMediaKit 封成 PS/RTP 推给上级。
 * <pre>
 * start ─▶ ForwardManager.pin：这路 1078 流没开就下发 0x9101（开着就共用），终端推上来后 RTMP 推给 ZLMediaKit
 *       ─▶ 等 ZLMediaKit 上有这路流（getMediaList）
 *       ─▶ startSendRtp（UDP / TCP 主动连过去）或 startSendRtpPassive（TCP 等对方连上来），拿到本地端口
 * stop  ─▶ stopSendRtp、拔钉子；钉子拔光、也没有第三方在看，宽限期后停 RTMP，平台里也没人看就下发 0x9102
 * </pre>
 * 一路 1078 流可以同时有多个发送端（多个上级、同一上级多次点播），按 SSRC 区分：同一路流里 SSRC 不能重复，
 * 这是 ZLMediaKit 区分发送端的方式。
 */
@Slf4j
public class ZlmCascadeMedia implements CascadeMedia {

    private record Send(String id, StreamId streamId, String ssrc, Transport transport, String dst, String owner,
                        Consumer<String> onEnded, Instant since, int[] localPort) {
    }

    private final ForwardManager manager;
    private final ZlmClient zlm;
    private final Supplier<ForwardSettings> forward;
    private final Supplier<String> mediaIp;
    private final Clock clock;
    private final Duration timeout;
    private final Executor executor;
    private final Map<String, Send> sends = new ConcurrentHashMap<>();

    /**
     * @param mediaIp  ZLMediaKit 对上级可达的地址（写进应答 SDP），和国标接入「设备推流地址」是同一个
     * @param timeout  从开始到发送端开好最多等多久（终端应答 + 推流 + ZLMediaKit 出流）
     * @param executor 等待在这里做（虚拟线程）
     */
    public ZlmCascadeMedia(ForwardManager manager, ZlmClient zlm, Supplier<ForwardSettings> forward,
                           Supplier<String> mediaIp, Clock clock, Duration timeout, Executor executor) {
        this.manager = manager;
        this.zlm = zlm;
        this.forward = forward;
        this.mediaIp = mediaIp;
        this.clock = clock;
        this.timeout = timeout;
        this.executor = executor;
    }

    @Override
    public CompletableFuture<SendSession> start(SendRequest request, Consumer<String> onEnded) {
        return CompletableFuture.supplyAsync(() -> doStart(request, onEnded), executor);
    }

    SendSession doStart(SendRequest req, Consumer<String> onEnded) {
        ForwardSettings f = forward.get();
        String ip = mediaIp.get();
        if (f.apiUrl().isBlank() || f.pushUrl().isBlank() || !f.hookReady() || ip == null || ip.isBlank()) {
            throw BizException.i18n(CommonError.UNAVAILABLE, "media.cascade.notConfigured");
        }
        StreamId id = StreamId.live(req.terminalId(), req.channel());
        String stream = ForwardUrls.streamName(id);
        for (Send s : sends.values()) {
            if (s.streamId().equals(id) && s.ssrc().equals(req.ssrc())) {
                throw BizException.i18n(CommonError.CONFLICT, "media.cascade.ssrcInUse", req.ssrc());
            }
        }
        long deadline = clock.millis() + timeout.toMillis();
        String sendId = UUID.randomUUID().toString();
        String dst = req.transport() == Transport.TCP_LISTEN ? "-" : req.dstIp() + ":" + req.dstPort();
        Send send = new Send(sendId, id, req.ssrc(), req.transport(), dst, req.owner(), onEnded, clock.instant(),
                new int[1]);
        sends.put(sendId, send);
        boolean senderStarted = false;
        try {
            StreamSession session = manager.pin(id, sendId, req.subStream() ? StreamType.SUB : StreamType.MAIN,
                    why -> executor.execute(() -> ended(sendId, why)));
            CommandReply reply = waitFor(session.started(), deadline - clock.millis());
            if (reply == null || !reply.success()) {
                throw BizException.i18n(CommonError.COMMAND_REJECTED, "media.cascade.terminalRejected");
            }
            waitOnline(f, stream, deadline);
            int port = req.transport() == Transport.TCP_LISTEN
                    ? zlm.startSendRtpPassive(f.apiUrl(), f.apiSecret(), f.app(), stream, req.ssrc())
                    : zlm.startSendRtp(f.apiUrl(), f.apiSecret(), f.app(), stream, req.ssrc(), req.dstIp(),
                    req.dstPort(), req.transport() == Transport.UDP);
            senderStarted = true;
            send.localPort()[0] = port;
            if (!sends.containsKey(sendId)) {
                // 等的过程中流已经没了
                throw BizException.i18n(MediaError.STREAM_NOT_FOUND, "media.cascade.streamGone");
            }
            log.info("国标级联：{} 开始推 {}（{}，{} → {}，SSRC {}）", req.owner(), stream, req.transport(), port, dst,
                    req.ssrc());
            return new SendSession(sendId, ip.strip(), port);
        } catch (RuntimeException e) {
            sends.remove(sendId);
            if (senderStarted) {
                stopSender(f, stream, req.ssrc());
            }
            manager.unpin(id, sendId);
            throw e;
        }
    }

    private static CommandReply waitFor(CompletableFuture<CommandReply> started, long remainMs) {
        try {
            return started.get(Math.max(1, remainMs), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw BizException.i18n(CommonError.COMMAND_TIMEOUT, "media.cascade.terminalTimeout");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw BizException.i18n(CommonError.COMMAND_TIMEOUT, "media.cascade.terminalTimeout");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof BizException b) {
                throw b;
            }
            throw BizException.i18n(CommonError.COMMAND_REJECTED, "media.cascade.terminalRejected");
        }
    }

    /** 等终端推上来、RTMP 推到 ZLMediaKit 上 */
    private void waitOnline(ForwardSettings f, String stream, long deadline) {
        while (true) {
            if (zlm.streamOnline(f.apiUrl(), f.apiSecret(), f.app(), stream)) {
                return;
            }
            if (clock.millis() >= deadline) {
                throw BizException.i18n(MediaError.PUBLISH_TIMEOUT, "media.cascade.publishTimeout");
            }
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw BizException.i18n(MediaError.PUBLISH_TIMEOUT, "media.cascade.publishTimeout");
            }
        }
    }

    @Override
    public void stop(String sessionId) {
        Send s = sends.remove(sessionId);
        if (s == null) {
            return;
        }
        stopSender(forward.get(), ForwardUrls.streamName(s.streamId()), s.ssrc());
        manager.unpin(s.streamId(), s.id());
        log.info("国标级联：{} 停推 {}", s.owner(), ForwardUrls.streamName(s.streamId()));
    }

    /** 持有因为别的原因结束（终端没开流、流关闭）：通知上层 */
    private void ended(String sendId, String why) {
        Send s = sends.remove(sendId);
        if (s == null) {
            return;
        }
        stopSender(forward.get(), ForwardUrls.streamName(s.streamId()), s.ssrc());
        log.info("国标级联：{} 的 {} 结束：{}", s.owner(), ForwardUrls.streamName(s.streamId()), why);
        try {
            s.onEnded().accept(why);
        } catch (RuntimeException e) {
            log.warn("国标级联：处理推流结束失败", e);
        }
    }

    private void stopSender(ForwardSettings f, String stream, String ssrc) {
        try {
            zlm.stopSendRtp(f.apiUrl(), f.apiSecret(), f.app(), stream, ssrc);
        } catch (BizException e) {
            // 流已经没了的话 ZLMediaKit 会报错，不影响
            log.debug("国标级联：停止发送 {} / {} 失败：{}", stream, ssrc, e.getMessage());
        }
    }

    @Override
    public List<SendView> sessions() {
        return sends.values().stream()
                .map(s -> new SendView(s.id(), s.streamId().terminalId(), s.streamId().channel(), s.owner(),
                        s.transport().name(), s.dst(), s.ssrc(), s.localPort()[0], s.since()))
                .sorted(Comparator.comparing(SendView::since))
                .toList();
    }

    /** 停机：停掉所有发送端 */
    public void close() {
        List.copyOf(sends.keySet()).forEach(this::stop);
    }
}

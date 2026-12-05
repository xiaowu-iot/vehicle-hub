package io.github.xiaowuiot.vehicle.media.relay;

import io.github.xiaowuiot.protocol.jt1078.media.rtmp.RtmpPublisher;
import io.github.xiaowuiot.protocol.jt1078.media.rtmp.RtmpRelay;
import io.github.xiaowuiot.vehicle.media.MediaProperties;
import io.github.xiaowuiot.vehicle.media.stream.CloseReason;
import io.github.xiaowuiot.vehicle.media.stream.StreamId;
import io.github.xiaowuiot.vehicle.media.stream.StreamListener;
import io.github.xiaowuiot.vehicle.media.stream.StreamSession;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;

/**
 * RTMP 转推：终端开始推流时把这路流转推给 ZLMediaKit / SRS，由它们出 HLS、WebRTC、RTSP。
 * <p>
 * 转推跟着按需拉流走：平台里有人看、终端在推才转推，转推本身不算观看人数、不会让流一直开着。
 * 对端断开时按 2、4、8……最长 30 秒退避重连（协议库 {@link RtmpPublisher}），流关闭时停止。
 */
@Slf4j
public class RtmpRelayListener implements StreamListener, AutoCloseable {

    /**
     * 流媒体服务器上的播放地址，没配置的为空。
     */
    public record RelayUrls(String flv, String hls, String webrtc) {
    }

    /**
     * @param state     CONNECTING / PUBLISHING / RETRYING / STOPPED
     * @param lastError 最近一次失败原因
     * @param bytesOut  已转推字节数
     */
    public record RelayStatus(String state, String lastError, long bytesOut) {
    }

    private final MediaProperties.Relay config;
    private final RtmpRelay relay;

    public RtmpRelayListener(MediaProperties.Relay config) {
        this.config = config;
        this.relay = new RtmpRelay(this::targetOf);
        this.relay.setAudio(config.isAudio());
        log.info("已开启 RTMP 转推：{}", mask(config.getUrl()));
    }

    /** 流标识 → 转推地址；返回 null 表示这路不转推。 */
    private String targetOf(String streamId) {
        StreamId id = StreamId.parse(streamId);
        if (id.kind() == StreamId.Kind.PLAYBACK && !config.isPlayback()) {
            return null;
        }
        return fill(config.getUrl(), id);
    }

    @Override
    public void onPublish(StreamSession session) {
        relay.attach(session.media());
    }

    @Override
    public void onClosed(StreamSession session, CloseReason reason) {
        relay.stop(session.id().toString());
    }

    public Optional<RelayStatus> status(StreamId id) {
        RtmpPublisher p = relay.get(id.toString());
        return p == null ? Optional.empty()
                : Optional.of(new RelayStatus(p.getState().name(), p.getLastError(), p.getBytesOut()));
    }

    public RelayUrls urls(StreamId id) {
        return new RelayUrls(fill(config.getFlvUrl(), id), fill(config.getHlsUrl(), id), fill(config.getWebrtcUrl(), id));
    }

    @Override
    public void close() {
        relay.shutdown();
    }

    private static String fill(String template, StreamId id) {
        return template == null || template.isBlank() ? null : template.replace("{streamId}", id.toString());
    }

    /** 日志里不打印推流鉴权参数。 */
    static String mask(String url) {
        int q = url.indexOf('?');
        return q < 0 ? url : url.substring(0, q) + "?…";
    }
}

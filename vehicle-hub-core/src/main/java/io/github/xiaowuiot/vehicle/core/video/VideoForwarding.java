package io.github.xiaowuiot.vehicle.core.video;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 视频转发（SPI）：给第三方签发流媒体服务器（ZLMediaKit）上的播放地址，由媒体模块实现，开放接口调用。
 * <p>
 * 签发地址不开流：第三方打开地址时流媒体服务器回调平台，平台再让终端推流；没人看了自动停。
 * 实现会按当前登录身份（含开放令牌）检查终端的数据权限。
 */
public interface VideoForwarding {

    /**
     * 签发一组播放地址。
     *
     * @param terminalId 终端号
     * @param channel    逻辑通道号 1~255
     */
    ForwardPlay issue(String terminalId, int channel);

    /**
     * 一路视频在流媒体服务器上的播放地址。
     *
     * @param stream    流媒体服务器上的流名（应用名/流名）
     * @param urls      各格式的地址，键为 flv、ws-flv、hls、fmp4、ts、rtsp、rtmp、webrtc 中启用的那些；地址里带令牌
     * @param expiresAt 令牌过期时间：只在建立播放连接时校验，看到一半过期不会断
     */
    record ForwardPlay(String terminalId, int channel, String stream, Map<String, String> urls, Instant expiresAt) {

        public ForwardPlay {
            // 保持格式的先后顺序：常用的在前，第三方看 JSON 一目了然
            urls = Collections.unmodifiableMap(new LinkedHashMap<>(urls));
        }
    }
}

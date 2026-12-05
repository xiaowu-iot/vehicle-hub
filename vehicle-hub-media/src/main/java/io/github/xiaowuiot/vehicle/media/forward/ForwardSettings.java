package io.github.xiaowuiot.vehicle.media.forward;

import io.github.xiaowuiot.vehicle.core.security.IpWhitelist;
import io.github.xiaowuiot.vehicle.media.stream.StreamType;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

/**
 * 视频转发的一份完整设置（不可变快照），由 {@link ForwardSettingsSource} 每次现取，页面上改了立即生效。
 *
 * @param apiUrl         ZLMediaKit 接口地址，平台访问它用
 * @param hookAllowedIps 允许回调的来源 IP 原文（展示用）
 * @param hookAllowed    解析后的白名单，{@link IpWhitelist#ANY} 表示不限
 * @param hookBaseUrl    ZLMediaKit 访问平台的地址（写回调配置用）
 * @param pushUrl        推流地址模板，含 {app}、{stream}
 * @param httpBaseUrl    第三方看到的 HTTP 地址前缀；没配置时用接口地址（内网对接够用）
 * @param grace          ZLMediaKit 报告没人看之后再等多久停流
 */
public record ForwardSettings(boolean enabled, String apiUrl, String apiSecret, String hookSecret,
                              String hookAllowedIps, IpWhitelist hookAllowed, String hookBaseUrl, String app,
                              String pushUrl, Set<ForwardFormat> formats, String httpBaseUrl, String rtspBaseUrl,
                              String rtmpBaseUrl, StreamType streamType, boolean audio, Duration grace,
                              Duration tokenTtl) {

    public ForwardSettings {
        formats = Set.copyOf(formats);
    }

    /** 回调密钥配置了才接受回调。 */
    public boolean hookReady() {
        return !hookSecret.isEmpty();
    }

    /** 某种格式的地址前缀，没配置返回空。 */
    public Optional<String> baseUrl(ForwardFormat.Base base) {
        String url = switch (base) {
            case HTTP -> httpBaseUrl.isEmpty() ? apiUrl : httpBaseUrl;
            case RTSP -> rtspBaseUrl;
            case RTMP -> rtmpBaseUrl;
        };
        return url.isEmpty() ? Optional.empty() : Optional.of(url);
    }
}

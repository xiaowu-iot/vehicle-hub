package io.github.xiaowuiot.vehicle.media.gb28181;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.core.video.VideoForwarding.ForwardPlay;
import io.github.xiaowuiot.vehicle.media.MediaError;
import io.github.xiaowuiot.vehicle.media.forward.ForwardFormat;
import io.github.xiaowuiot.vehicle.media.forward.ForwardSettings;
import io.github.xiaowuiot.vehicle.media.forward.ForwardUrls;
import io.github.xiaowuiot.vehicle.media.play.PlayTokenService;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 签发国标通道在 ZLMediaKit 上的播放地址：平台视频页（HTTP-FLV / WS-FLV，mpegts.js 播放）和开放接口（按「视频转发」
 * 里启用的格式）共用。签发地址不点播，有人打开地址时 ZLMediaKit 回调平台才 INVITE（见 {@link GbPlayManager}）。
 */
public class GbPlayService {

    /**
     * 平台视频页用的播放信息。
     *
     * @param url  HTTP-FLV 地址（浏览器直接连 ZLMediaKit）
     * @param urls 「视频转发」里启用的各格式地址
     */
    public record GbPlayView(String streamId, String deviceId, String channelId, String url, Map<String, String> urls,
                             Instant expiresAt) {
    }

    private final Supplier<ForwardSettings> forward;
    private final Supplier<GbMediaSettings> settings;
    private final PlayTokenService tokens;
    private final GbPlayManager manager;
    private final AccessGuard guard;

    public GbPlayService(Supplier<ForwardSettings> forward, Supplier<GbMediaSettings> settings,
                         PlayTokenService tokens, GbPlayManager manager, AccessGuard guard) {
        this.forward = forward;
        this.settings = settings;
        this.tokens = tokens;
        this.manager = manager;
        this.guard = guard;
    }

    /** 开放接口：各格式地址。 */
    public ForwardPlay issue(String deviceId, String channelId) {
        Issued i = sign(deviceId, channelId);
        Map<String, String> urls = ForwardUrls.playUrls(i.forward, i.app, i.stream, i.token.token());
        if (urls.isEmpty()) {
            throw new BizException(MediaError.FORWARD_NOT_CONFIGURED);
        }
        return new ForwardPlay(i.deviceId, 0, i.channelId, i.app + "/" + i.stream, urls, i.token.expiresAt());
    }

    /** 平台视频页：HTTP-FLV 地址（和开放接口用同一种令牌，地址前缀用「视频转发」的 HTTP 地址前缀）。 */
    public GbPlayView play(String deviceId, String channelId) {
        Issued i = sign(deviceId, channelId);
        String base = i.forward.baseUrl(ForwardFormat.Base.HTTP).orElseThrow(
                () -> new BizException(MediaError.GB28181_NOT_CONFIGURED));
        String flv = ForwardUrls.playUrl(ForwardFormat.FLV, base, i.app, i.stream, i.token.token());
        return new GbPlayView(i.stream, i.deviceId, i.channelId, flv,
                ForwardUrls.playUrls(i.forward, i.app, i.stream, i.token.token()), i.token.expiresAt());
    }

    /**
     * @param zlmReady ZLMediaKit 的接口地址和回调密钥都配好了（在「视频转发」页面）
     * @param httpBaseUrl 浏览器访问 ZLMediaKit 的地址前缀
     */
    public record MediaSettingsView(String mediaIp, String streamTransport, String app, boolean zlmReady,
                                    String httpBaseUrl) {
    }

    public MediaSettingsView settingsView() {
        GbMediaSettings g = settings.get();
        ForwardSettings f = forward.get();
        return new MediaSettingsView(g.mediaIp(), g.transport().name(), g.app(),
                !f.apiUrl().isEmpty() && f.hookReady(), f.baseUrl(ForwardFormat.Base.HTTP).orElse(""));
    }

    /** 正在点播的流（按数据权限过滤）。 */
    public List<GbPlayManager.PlayView> plays() {
        return manager.plays().stream().filter(p -> guard.canAccessTerminal(p.deviceId())).toList();
    }

    private record Issued(String deviceId, String channelId, ForwardSettings forward, String app, String stream,
                          PlayTokenService.IssuedToken token) {
    }

    private Issued sign(String deviceId, String channelId) {
        String dev = deviceId == null ? "" : deviceId.strip();
        String ch = channelId == null || channelId.isBlank() ? dev : channelId.strip();
        if (!GbStreams.validId(dev) || !GbStreams.validId(ch)) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "media.gb28181.idInvalid");
        }
        GbMediaSettings g = settings.get();
        if (!g.enabled()) {
            throw new BizException(CommonError.UNAVAILABLE);
        }
        ForwardSettings f = forward.get();
        if (f.apiUrl().isEmpty() || !f.hookReady()) {
            throw new BizException(MediaError.GB28181_NOT_CONFIGURED);
        }
        guard.checkTerminal(dev);
        String stream = GbStreams.name(dev, ch);
        var token = tokens.issue(GbStreams.subject(g.app(), stream), PlayTokenService.Scope.GB28181, f.tokenTtl());
        return new Issued(dev, ch, f, g.app(), stream, token);
    }
}

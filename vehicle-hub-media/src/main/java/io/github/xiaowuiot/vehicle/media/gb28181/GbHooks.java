package io.github.xiaowuiot.vehicle.media.gb28181;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.media.forward.ForwardHooks.HookEvent;
import io.github.xiaowuiot.vehicle.media.forward.ForwardHooks.NoneReaderReply;
import io.github.xiaowuiot.vehicle.media.forward.ForwardHooks.Reply;
import io.github.xiaowuiot.vehicle.media.forward.ForwardSettings;
import io.github.xiaowuiot.vehicle.media.forward.ForwardUrls;
import io.github.xiaowuiot.vehicle.media.play.PlayTokenService;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * ZLMediaKit 回调里国标应用名（默认 rtp）下的流。回调本身的认证（回调密钥、来源 IP）和视频转发共用，
 * 由控制器先做；这里只管令牌和点播调度：
 * <ul>
 *   <li>on_play、on_stream_not_found：校验地址里的令牌（绑定这一路流、有有效期），通过才放行 / 才 INVITE；</li>
 *   <li>on_stream_none_reader：平台在点播的流先不关，宽限期后平台 BYE；</li>
 *   <li>on_publish：只放行平台正在点播的流名，防止有人往这些流名上推假画面；</li>
 *   <li>on_rtp_server_timeout：设备不推流或推断了，清理点播。</li>
 * </ul>
 */
@Slf4j
public class GbHooks {

    /**
     * on_rtp_server_timeout 的请求体。
     *
     * @param streamId 流名
     */
    public record RtpTimeoutEvent(String mediaServerId, String app, String vhost,
                                  @JsonProperty("stream_id") String streamId,
                                  @JsonProperty("local_port") Integer localPort,
                                  @JsonProperty("tcp_mode") Integer tcpMode, Long ssrc) {
    }

    private final Supplier<ForwardSettings> forward;
    private final Supplier<GbMediaSettings> settings;
    private final PlayTokenService tokens;
    private final GbPlayManager manager;
    private final Executor executor;

    /** @param executor INVITE 在这里异步执行（等设备应答要几秒，回调要尽快返回） */
    public GbHooks(Supplier<ForwardSettings> forward, Supplier<GbMediaSettings> settings, PlayTokenService tokens,
                   GbPlayManager manager, Executor executor) {
        this.forward = forward;
        this.settings = settings;
        this.tokens = tokens;
        this.manager = manager;
        this.executor = executor;
    }

    /** 这个应用名是不是国标的。 */
    public boolean handles(String app) {
        GbMediaSettings s = settings.get();
        return s.enabled() && s.app().equals(app);
    }

    public Reply onPlay(HookEvent e) {
        if (authorize(e).isEmpty()) {
            log.info("国标点播：拒绝播放 {}/{}（来自 {}），令牌无效或已过期", e.app(), e.stream(), e.ip());
            return Reply.deny(Messages.get("media.forward.hook.tokenInvalid"));
        }
        manager.readerSeen(e.stream());
        return Reply.ok();
    }

    public Reply onStreamNotFound(HookEvent e) {
        Optional<GbStreams.Key> key = authorize(e);
        if (key.isEmpty()) {
            log.info("国标点播：不点播 {}/{}（来自 {}），令牌无效或已过期", e.app(), e.stream(), e.ip());
            return Reply.deny(Messages.get("media.forward.hook.tokenInvalid"));
        }
        // ZLMediaKit 不看这个应答，播放器会等到 general.maxStreamWaitMS；点播放到后台，回调马上返回
        executor.execute(() -> manager.acquire(key.get().deviceId(), key.get().channelId()));
        return Reply.ok();
    }

    public NoneReaderReply onNoneReader(HookEvent e) {
        return new NoneReaderReply(0, !manager.noReader(e.stream()));
    }

    public Reply onPublish(HookEvent e) {
        if (!manager.expecting(e.stream())) {
            log.warn("国标点播：拒绝推流 {}/{}（来自 {}），平台没有点播这一路", e.app(), e.stream(), e.ip());
            return Reply.deny(Messages.get("media.gb28181.hook.notExpected"));
        }
        return Reply.ok();
    }

    public Reply onRtpServerTimeout(RtpTimeoutEvent e) {
        if (e.streamId() != null && handles(e.app() == null ? settings.get().app() : e.app())) {
            manager.rtpTimeout(e.streamId());
        }
        return Reply.ok();
    }

    /** 转发连接参数配置好了、流名合法、令牌属于这一路流且没过期。 */
    private Optional<GbStreams.Key> authorize(HookEvent e) {
        String token = ForwardUrls.query(e.params()).get("token");
        return GbStreams.parse(e.stream())
                .filter(k -> tokens.verify(GbStreams.subject(e.app(), e.stream()), PlayTokenService.Scope.GB28181,
                        token));
    }
}


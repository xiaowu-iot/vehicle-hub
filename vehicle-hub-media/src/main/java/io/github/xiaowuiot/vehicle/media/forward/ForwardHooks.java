package io.github.xiaowuiot.vehicle.media.forward;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.media.play.PlayTokenService;
import io.github.xiaowuiot.vehicle.media.stream.StreamId;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * ZLMediaKit 回调的处理。只管设置里那个应用名下、按平台规则命名的流（{终端号}_{通道}），别的应用一律放行、不干预——
 * 同一台 ZLMediaKit 上可能还有别的业务。
 * <ul>
 *   <li>on_play：校验地址里的转发令牌（绑定这一路流、有有效期），通过才让播放。</li>
 *   <li>on_stream_not_found：同样先校验令牌，通过才开流——没有有效令牌的人碰不到终端。</li>
 *   <li>on_stream_none_reader：平台持有的流先不关（{@code close=false}），宽限期后由平台停推；
 *       平台没持有的（比如平台重启前留下的）让 ZLMediaKit 直接关。</li>
 *   <li>on_publish：平台应用名下只接受带推流签名的推流，防止别人往这些流名上推假画面。</li>
 * </ul>
 * 回调本身的认证（回调密钥、来源 IP）在 {@link #authenticated} 里，由控制器先调用。
 */
@Slf4j
public class ForwardHooks {

    /**
     * ZLMediaKit 回调的请求体，各回调字段的并集，用不到的为空。
     *
     * @param params 播放 / 推流地址里的参数串，原样的 a=1&amp;b=2
     */
    public record HookEvent(String mediaServerId, String app, String stream, String vhost, String schema,
                            String params, String ip, String id) {
    }

    /** on_play、on_publish、on_stream_not_found 的应答：code 0 放行，非 0 拒绝。 */
    public record Reply(int code, String msg) {

        public static Reply ok() {
            return new Reply(0, "success");
        }

        public static Reply deny(String msg) {
            return new Reply(-1, msg);
        }
    }

    /** on_stream_none_reader 的应答。 */
    public record NoneReaderReply(int code, boolean close) {
    }

    private final Supplier<ForwardSettings> settings;
    private final PlayTokenService tokens;
    private final ForwardManager manager;
    private final Executor executor;

    /** @param executor 开流在这里异步执行（等终端应答要几秒，回调要尽快返回） */
    public ForwardHooks(Supplier<ForwardSettings> settings, PlayTokenService tokens, ForwardManager manager,
                        Executor executor) {
        this.settings = settings;
        this.tokens = tokens;
        this.manager = manager;
        this.executor = executor;
    }

    /** 回调是否可信：配置了回调密钥且一致，来源 IP 在白名单内（没配白名单不限）。 */
    public boolean authenticated(String secret, String remoteIp) {
        ForwardSettings s = settings.get();
        return s.hookReady() && ForwardUrls.secretMatches(s.hookSecret(), secret) && s.hookAllowed().allows(remoteIp);
    }

    public Reply onPlay(HookEvent e) {
        ForwardSettings s = settings.get();
        if (!s.app().equals(e.app())) {
            return Reply.ok();
        }
        Optional<StreamId> id = authorize(s, e);
        if (id.isEmpty()) {
            log.info("视频转发：拒绝播放 {}/{}（来自 {}），令牌无效或已过期", e.app(), e.stream(), e.ip());
            return Reply.deny(Messages.get("media.forward.hook.tokenInvalid"));
        }
        manager.readerSeen(id.get());
        return Reply.ok();
    }

    public Reply onStreamNotFound(HookEvent e) {
        ForwardSettings s = settings.get();
        if (!s.app().equals(e.app())) {
            return Reply.ok();
        }
        Optional<StreamId> id = authorize(s, e);
        if (id.isEmpty()) {
            log.info("视频转发：不开流 {}/{}（来自 {}），令牌无效或已过期", e.app(), e.stream(), e.ip());
            return Reply.deny(Messages.get("media.forward.hook.tokenInvalid"));
        }
        // ZLMediaKit 不看这个应答，播放器会等到 general.maxStreamWaitMS；开流放到后台，回调马上返回
        executor.execute(() -> manager.acquire(id.get()));
        return Reply.ok();
    }

    public NoneReaderReply onNoneReader(HookEvent e) {
        ForwardSettings s = settings.get();
        if (!s.app().equals(e.app())) {
            return new NoneReaderReply(0, false);
        }
        Optional<StreamId> id = ForwardUrls.parseStream(e.stream());
        if (id.isEmpty()) {
            return new NoneReaderReply(0, false);
        }
        return new NoneReaderReply(0, !manager.noReader(id.get()));
    }

    public Reply onPublish(HookEvent e) {
        ForwardSettings s = settings.get();
        if (!s.app().equals(e.app())) {
            return Reply.ok();
        }
        String sign = ForwardUrls.query(e.params()).get("sign");
        if (ForwardUrls.parseStream(e.stream()).isEmpty()
                || !ForwardUrls.verifySign(s.hookSecret(), s.app(), e.stream(), sign)) {
            log.warn("视频转发：拒绝推流 {}/{}（来自 {}），推流签名不对", e.app(), e.stream(), e.ip());
            return Reply.deny(Messages.get("media.forward.hook.signInvalid"));
        }
        return Reply.ok();
    }

    /** 转发开着、流名合法、令牌属于这一路流且没过期。 */
    private Optional<StreamId> authorize(ForwardSettings s, HookEvent e) {
        if (!s.enabled()) {
            return Optional.empty();
        }
        String token = ForwardUrls.query(e.params()).get("token");
        return ForwardUrls.parseStream(e.stream())
                .filter(id -> tokens.verify(id, PlayTokenService.Scope.FORWARD, token));
    }
}

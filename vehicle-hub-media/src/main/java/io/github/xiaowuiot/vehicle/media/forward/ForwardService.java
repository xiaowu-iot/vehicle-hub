package io.github.xiaowuiot.vehicle.media.forward;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.core.video.VideoForwarding;
import io.github.xiaowuiot.vehicle.media.MediaError;
import io.github.xiaowuiot.vehicle.media.MediaProperties;
import io.github.xiaowuiot.vehicle.media.forward.ForwardDtos.ApplyResult;
import io.github.xiaowuiot.vehicle.media.forward.ForwardDtos.Check;
import io.github.xiaowuiot.vehicle.media.forward.ForwardDtos.SessionView;
import io.github.xiaowuiot.vehicle.media.forward.ForwardDtos.SettingsView;
import io.github.xiaowuiot.vehicle.media.forward.ForwardDtos.TestRequest;
import io.github.xiaowuiot.vehicle.media.forward.ForwardDtos.TestResult;
import io.github.xiaowuiot.vehicle.media.gb28181.GbPlayService;
import io.github.xiaowuiot.vehicle.media.play.PlayTokenService;
import io.github.xiaowuiot.vehicle.media.stream.StreamId;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 视频转发的对外和后台功能：签发第三方播放地址（{@link VideoForwarding}，开放接口用）、设置展示、
 * 测试 ZLMediaKit 连接、把回调配置写进 ZLMediaKit、当前转发列表。
 */
@Slf4j
public class ForwardService implements VideoForwarding {

    private final Supplier<ForwardSettings> settings;
    private final boolean runtimeSettings;
    private final PlayTokenService tokens;
    private final ForwardManager manager;
    private final ForwardRelay relay;
    private final ZlmClient zlm;
    private final DeviceDirectory directory;
    private final AccessGuard guard;
    private final MediaProperties.Talk talk;
    private final Supplier<GbPlayService> gb;

    /** @param runtimeSettings 设置能不能在页面上改（本节点有平台角色） */
    public ForwardService(Supplier<ForwardSettings> settings, boolean runtimeSettings, PlayTokenService tokens,
                          ForwardManager manager, ForwardRelay relay, ZlmClient zlm, DeviceDirectory directory,
                          AccessGuard guard, MediaProperties.Talk talk, Supplier<GbPlayService> gb) {
        this.settings = settings;
        this.runtimeSettings = runtimeSettings;
        this.tokens = tokens;
        this.manager = manager;
        this.relay = relay;
        this.zlm = zlm;
        this.directory = directory;
        this.guard = guard;
        this.talk = talk;
        this.gb = gb;
    }

    // ======================= 签发地址 =======================

    @Override
    public ForwardPlay issue(String terminalId, int channel) {
        ForwardSettings s = settings.get();
        if (!s.enabled()) {
            throw new BizException(MediaError.FORWARD_DISABLED);
        }
        if (channel < 1 || channel > 255) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "media.forward.channelInvalid", channel);
        }
        if (talk.isEnabled() && channel == talk.getChannel()) {
            throw new BizException(MediaError.CHANNEL_RESERVED);
        }
        String tid = terminalId == null ? "" : terminalId.strip();
        if (tid.isEmpty()) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "media.forward.vehicleOrTerminalRequired");
        }
        guard.checkTerminal(tid);
        StreamId id = StreamId.live(tid, channel);
        var token = tokens.issue(id, PlayTokenService.Scope.FORWARD, s.tokenTtl());
        Map<String, String> urls = ForwardUrls.playUrls(s, id, token.token());
        if (urls.isEmpty()) {
            throw new BizException(MediaError.FORWARD_NOT_CONFIGURED);
        }
        return new ForwardPlay(tid, channel, null, s.app() + "/" + ForwardUrls.streamName(id), urls, token.expiresAt());
    }

    /** 国标通道：地址在国标的应用名下，令牌、格式、有效期和 1078 转发一致。国标点播关闭时不可用。 */
    @Override
    public ForwardPlay issueGb28181(String deviceId, String channelId) {
        GbPlayService service = gb.get();
        if (service == null) {
            throw new BizException(CommonError.UNAVAILABLE);
        }
        return service.issue(deviceId, channelId);
    }

    /** 后台用：按车辆（取绑定的主终端）或终端号签发。 */
    public ForwardPlay issue(Long vehicleId, String terminalId, int channel) {
        if (vehicleId != null) {
            guard.checkVehicle(vehicleId);
            String tid = directory.findByVehicle(vehicleId).map(DeviceRef::terminalId)
                    .orElseThrow(() -> new BizException(MediaError.NO_TERMINAL));
            return issue(tid, channel);
        }
        return issue(terminalId, channel);
    }

    // ======================= 后台 =======================

    public SettingsView settingsView() {
        ForwardSettings s = settings.get();
        Map<String, String> hookUrls = new LinkedHashMap<>();
        if (!s.hookBaseUrl().isEmpty()) {
            ForwardUrls.HOOKS.forEach(h -> hookUrls.put("hook." + h, maskSecret(ForwardUrls.hookUrl(s, h))));
        }
        return new SettingsView(s.enabled(), s.apiUrl(), !s.apiSecret().isEmpty(), s.hookReady(), s.hookAllowedIps(),
                s.hookBaseUrl(), s.app(), s.pushUrl(), s.formats().stream().sorted().map(Enum::name).toList(),
                s.httpBaseUrl(), s.rtspBaseUrl(), s.rtmpBaseUrl(), s.streamType(), s.audio(), s.grace().toSeconds(),
                s.tokenTtl().toMinutes(), hookUrls, runtimeSettings);
    }

    /** 测试连接：读 ZLMediaKit 的配置并检查回调相关的几项。连不上不抛异常，结果里说明原因。 */
    public TestResult test(TestRequest req) {
        ForwardSettings s = settings.get();
        String apiUrl = req == null || blank(req.apiUrl()) ? s.apiUrl() : req.apiUrl().strip();
        String secret = req == null || blank(req.apiSecret()) ? s.apiSecret() : req.apiSecret().strip();
        Map<String, String> config;
        try {
            config = zlm.serverConfig(apiUrl, secret);
        } catch (BizException e) {
            return new TestResult(false, e.getMessage(), null, List.of());
        }
        return new TestResult(true, Messages.get("media.forward.test.ok"), config.get("general.mediaServerId"),
                checks(s, config));
    }

    /**
     * 把回调配置写进 ZLMediaKit（setServerConfig，会写回它的 config.ini，回调地址下一次事件就生效）：
     * 打开 hook.enable，四个回调指向平台。需要先配置好接口地址、回调密钥和平台地址。
     */
    public ApplyResult applyHooks() {
        ForwardSettings s = settings.get();
        if (!s.hookReady()) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "media.forward.hookSecretMissing");
        }
        if (s.hookBaseUrl().isEmpty()) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "media.forward.hookBaseUrlMissing");
        }
        Map<String, String> values = new LinkedHashMap<>();
        values.put("hook.enable", "1");
        ForwardUrls.HOOKS.forEach(h -> values.put("hook." + h, ForwardUrls.hookUrl(s, h)));
        int changed = zlm.setServerConfig(s.apiUrl(), s.apiSecret(), values);
        log.info("{} 把视频转发回调写入 ZLMediaKit（{}），改动 {} 项",
                guard.currentUser().map(AccessGuard.CurrentUser::username).orElse("-"), s.apiUrl(), changed);
        return new ApplyResult(changed, checks(s, zlm.serverConfig(s.apiUrl(), s.apiSecret())));
    }

    public List<SessionView> sessions() {
        return manager.holds().stream()
                .filter(h -> guard.canAccessTerminal(h.streamId().terminalId()))
                .map(h -> new SessionView(h.streamId().toString(), h.streamId().terminalId(), h.streamId().channel(),
                        h.stream(), h.since(), h.until(), h.publishing(), h.viewers(),
                        relay.status(h.streamId()).orElse(null)))
                .toList();
    }

    /** 回调相关配置项的检查：hook.enable、四个回调地址、protocol.auto_close。 */
    static List<Check> checks(ForwardSettings s, Map<String, String> config) {
        List<Check> out = new ArrayList<>();
        String enable = config.getOrDefault("hook.enable", "");
        out.add(new Check("hook.enable", enable, enable.equals("1") || enable.equalsIgnoreCase("true"), true,
                Messages.get("media.forward.check.hookEnable")));
        for (String hook : ForwardUrls.HOOKS) {
            String key = "hook." + hook;
            String value = config.getOrDefault(key, "");
            boolean ok = s.hookBaseUrl().isEmpty() || !s.hookReady()
                    ? value.contains(ForwardUrls.HOOK_PATH + hook) && value.contains("secret=")
                    : value.equals(ForwardUrls.hookUrl(s, hook));
            String expected = s.hookBaseUrl().isEmpty() ? ForwardUrls.HOOK_PATH + hook + "?secret=***"
                    : maskSecret(ForwardUrls.hookUrl(s, hook));
            // on_publish 只是防假推流；on_rtp_server_timeout 只有国标点播用（没配时设备不推流要等宽限期才清理）
            boolean optional = hook.equals("on_publish") || hook.equals("on_rtp_server_timeout");
            String hint = hook.equals("on_publish") ? "media.forward.check.onPublish"
                    : hook.equals("on_rtp_server_timeout") ? "media.forward.check.onRtpServerTimeout"
                    : "media.forward.check.hookUrl";
            out.add(new Check(key, maskSecret(value), ok, !optional, Messages.get(hint, expected)));
        }
        String autoClose = config.getOrDefault("protocol.auto_close", "");
        boolean autoCloseOn = autoClose.equals("1") || autoClose.equalsIgnoreCase("true");
        out.add(new Check("protocol.auto_close", autoClose, !autoCloseOn, false,
                Messages.get("media.forward.check.autoClose")));
        return out;
    }

    /** 回调地址里的 secret 参数不回显。 */
    static String maskSecret(String url) {
        return url.replaceAll("(?<=[?&]secret=)[^&]*", "***");
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}

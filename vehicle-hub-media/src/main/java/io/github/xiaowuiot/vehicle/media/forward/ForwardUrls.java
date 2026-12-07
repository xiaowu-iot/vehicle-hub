package io.github.xiaowuiot.vehicle.media.forward;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.media.stream.StreamId;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 视频转发的命名和地址：流名、第三方播放地址、推流地址（带签名）、回调地址。
 * <pre>
 * 流名      {终端号}_{通道}，例如 13800138000_1；地址固定，第三方可以长期保存，令牌另外换
 * 播放地址  按 {@link ForwardFormat} 的规则拼，末尾带 token=播放令牌
 * 推流地址  推流模板换掉 {app}、{stream}，再加 sign=HMAC(回调密钥, 应用/流) —— on_publish 回调据此只放行平台自己的推流
 * 回调地址  {平台地址}/media/forward/hook/{回调名}?secret=回调密钥
 * </pre>
 */
public final class ForwardUrls {

    /** 平台处理的 ZLMediaKit 回调，名字和 config.ini 里 [hook] 的键一致。on_rtp_server_timeout 是国标点播用的。 */
    public static final List<String> HOOKS = List.of("on_play", "on_publish", "on_stream_not_found",
            "on_stream_none_reader", "on_rtp_server_timeout");

    public static final String HOOK_PATH = "/media/forward/hook/";

    private static final Pattern STREAM = Pattern.compile("([0-9A-Za-z]{1,32})_(\\d{1,3})");
    private static final int SIGN_BYTES = 16;

    private ForwardUrls() {
    }

    public static String streamName(StreamId id) {
        return id.terminalId() + "_" + id.channel();
    }

    /** ZLMediaKit 回调里的流名 → 实时流标识；不是平台的命名规则（或通道不合法）返回空。 */
    public static Optional<StreamId> parseStream(String name) {
        var m = name == null ? null : STREAM.matcher(name);
        if (m == null || !m.matches()) {
            return Optional.empty();
        }
        int channel = Integer.parseInt(m.group(2));
        if (channel < 1 || channel > 255) {
            return Optional.empty();
        }
        try {
            return Optional.of(StreamId.live(m.group(1), channel));
        } catch (BizException e) {
            return Optional.empty();
        }
    }

    /** 启用且配置了地址前缀的各格式播放地址，按 {@link ForwardFormat} 的顺序。 */
    public static Map<String, String> playUrls(ForwardSettings s, StreamId id, String token) {
        return playUrls(s, s.app(), streamName(id), token);
    }

    /** 任意应用、流名的各格式播放地址（国标流在自己的应用名下）。 */
    public static Map<String, String> playUrls(ForwardSettings s, String app, String stream, String token) {
        Map<String, String> out = new LinkedHashMap<>();
        for (ForwardFormat f : ForwardFormat.values()) {
            if (s.formats().contains(f)) {
                s.baseUrl(f.base()).ifPresent(base -> out.put(f.key(), playUrl(f, base, app, stream, token)));
            }
        }
        return out;
    }

    public static String playUrl(ForwardFormat format, String base, String app, String stream, String token) {
        String path = "/" + app + "/" + stream;
        String t = "token=" + encode(token);
        return switch (format) {
            case FLV -> base + path + ".live.flv?" + t;
            case WS_FLV -> websocket(base) + path + ".live.flv?" + t;
            case HLS -> base + path + "/hls.m3u8?" + t;
            case FMP4 -> base + path + ".live.mp4?" + t;
            case TS -> base + path + ".live.ts?" + t;
            case RTSP, RTMP -> base + path + "?" + t;
            case WEBRTC -> base + "/index/api/webrtc?app=" + encode(app) + "&stream=" + encode(stream)
                    + "&type=play&" + t;
        };
    }

    /** 转推到 ZLMediaKit 的地址；配置了回调密钥时带上签名。 */
    public static String pushUrl(ForwardSettings s, StreamId id) {
        String stream = streamName(id);
        String url = s.pushUrl().replace("{app}", s.app()).replace("{stream}", stream);
        if (!s.hookReady()) {
            return url;
        }
        return url + (url.contains("?") ? "&" : "?") + "sign=" + sign(s.hookSecret(), s.app(), stream);
    }

    /** 回调地址：写进 ZLMediaKit 的 [hook] 配置。 */
    public static String hookUrl(ForwardSettings s, String hook) {
        return s.hookBaseUrl() + HOOK_PATH + hook + "?secret=" + encode(s.hookSecret());
    }

    /** 推流签名：base64url( HMAC-SHA256(回调密钥, "push" \0 应用/流) 前 16 字节 )。 */
    public static String sign(String secret, String app, String stream) {
        byte[] head = Arrays.copyOf(mac(secret, app, stream), SIGN_BYTES);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(head);
    }

    public static boolean verifySign(String secret, String app, String stream, String sign) {
        if (secret.isEmpty() || sign == null || sign.isEmpty()) {
            return false;
        }
        return MessageDigest.isEqual(sign(secret, app, stream).getBytes(StandardCharsets.US_ASCII),
                sign.getBytes(StandardCharsets.US_ASCII));
    }

    /** 常量时间比较两个密钥，空的一律不相等。 */
    public static boolean secretMatches(String expected, String actual) {
        return !expected.isEmpty() && actual != null && MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8), actual.getBytes(StandardCharsets.UTF_8));
    }

    /** 解析 URL 参数串（ZLMediaKit 回调里的 params，原样的 a=1&b=2）。重复的键取第一个。 */
    public static Map<String, String> query(String params) {
        Map<String, String> out = new HashMap<>();
        if (params == null || params.isEmpty()) {
            return out;
        }
        String q = params.startsWith("?") ? params.substring(1) : params;
        for (String pair : q.split("&")) {
            int eq = pair.indexOf('=');
            String key = eq < 0 ? pair : pair.substring(0, eq);
            String value = eq < 0 ? "" : pair.substring(eq + 1);
            try {
                out.putIfAbsent(URLDecoder.decode(key, StandardCharsets.UTF_8),
                        URLDecoder.decode(value, StandardCharsets.UTF_8));
            } catch (IllegalArgumentException e) {
                // 编码不合法的参数忽略
            }
        }
        return out;
    }

    private static byte[] mac(String secret, String app, String stream) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(("push\0" + app + "/" + stream).getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("推流签名失败", e);
        }
    }

    private static String websocket(String base) {
        return base.startsWith("https://") ? "wss://" + base.substring(8)
                : base.startsWith("http://") ? "ws://" + base.substring(7) : base;
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}

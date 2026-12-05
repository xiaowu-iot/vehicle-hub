package io.github.xiaowuiot.vehicle.platform.setting;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.geo.CoordinateSystem;
import io.github.xiaowuiot.vehicle.core.security.IpWhitelist;
import io.github.xiaowuiot.vehicle.platform.device.RegistrationPolicy;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.net.URI;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * 页面上可以改的系统设置。新增设置项在这里加一个枚举值即可，接口和缓存自动支持。
 * <p>
 * {@code publicRead} 为 true 的项任何登录用户都能读（前端初始化地图要用），其余要 {@code setting:manage}。
 * {@code listed} 为 false 的项有自己的设置页（比如视频转发），不在通用的系统设置列表里出现，读写仍走同一套接口；
 * 别的模块通过 {@link io.github.xiaowuiot.vehicle.core.config.RuntimeSettings} 按键读取。
 */
@Getter
@Accessors(fluent = true)
public enum SettingKey {

    PLATFORM_NAME("platform.name", "platform.setting.platform.name", "vehicle-hub", true, v -> v.length() <= 64),
    MAP_TILE_PROVIDER("map.tile-provider", "platform.setting.map.tile-provider", "amap", true,
            v -> v.matches("amap|tianditu|osm|custom")),
    MAP_TILE_URL("map.tile-url", "platform.setting.map.tile-url", "", true, v -> v.length() <= 512),
    MAP_TILE_KEY("map.tile-key", "platform.setting.map.tile-key", "", true, v -> v.length() <= 128),
    MAP_COORDINATE("map.coordinate", "platform.setting.map.coordinate", "GCJ02", true,
            v -> Arrays.stream(CoordinateSystem.values()).anyMatch(c -> c.name().equals(v))),
    MAP_CENTER("map.center", "platform.setting.map.center", "116.397,39.909", true,
            v -> v.matches("-?\\d{1,3}(\\.\\d+)?,-?\\d{1,2}(\\.\\d+)?")),
    MAP_ZOOM("map.zoom", "platform.setting.map.zoom", "11", true, v -> v.matches("\\d{1,2}")),
    REGISTRATION_POLICY("device.registration-policy", "platform.setting.device.registration-policy", null, false,
            v -> Arrays.stream(RegistrationPolicy.values()).anyMatch(p -> p.name().equals(v))),

    // 视频转发（媒体模块读取，没改过时用 vh.media.forward.* 的配置），在「视频转发」页面设置
    FORWARD_ENABLED("media.forward.enabled", "platform.setting.media.forward.enabled", SettingKey::bool),
    FORWARD_API_URL("media.forward.api-url", "platform.setting.media.forward.api-url", url("http", "https")),
    FORWARD_API_SECRET("media.forward.api-secret", "platform.setting.media.forward.api-secret",
            v -> v.length() <= 128 && v.matches("\\S+")),
    FORWARD_HOOK_SECRET("media.forward.hook-secret", "platform.setting.media.forward.hook-secret",
            v -> v.matches("[A-Za-z0-9_-]{16,128}")),
    FORWARD_HOOK_ALLOWED_IPS("media.forward.hook-allowed-ips", "platform.setting.media.forward.hook-allowed-ips",
            SettingKey::ipList),
    FORWARD_HOOK_BASE_URL("media.forward.hook-base-url", "platform.setting.media.forward.hook-base-url",
            url("http", "https")),
    FORWARD_APP("media.forward.app", "platform.setting.media.forward.app", v -> v.matches("[A-Za-z0-9_-]{1,32}")),
    FORWARD_PUSH_URL("media.forward.push-url", "platform.setting.media.forward.push-url",
            v -> v.contains("{stream}") && url("rtmp").test(v.replace("{app}", "a").replace("{stream}", "s"))),
    FORWARD_FORMATS("media.forward.formats", "platform.setting.media.forward.formats",
            v -> v.matches("(FLV|WS_FLV|HLS|FMP4|TS|RTSP|RTMP|WEBRTC)(,(FLV|WS_FLV|HLS|FMP4|TS|RTSP|RTMP|WEBRTC))*")),
    FORWARD_HTTP_BASE_URL("media.forward.http-base-url", "platform.setting.media.forward.http-base-url", url("http", "https")),
    FORWARD_RTSP_BASE_URL("media.forward.rtsp-base-url", "platform.setting.media.forward.rtsp-base-url", url("rtsp", "rtsps")),
    FORWARD_RTMP_BASE_URL("media.forward.rtmp-base-url", "platform.setting.media.forward.rtmp-base-url", url("rtmp", "rtmps")),
    FORWARD_STREAM_TYPE("media.forward.stream-type", "platform.setting.media.forward.stream-type", v -> v.matches("MAIN|SUB")),
    FORWARD_AUDIO("media.forward.audio", "platform.setting.media.forward.audio", SettingKey::bool),
    FORWARD_GRACE_SECONDS("media.forward.grace-seconds", "platform.setting.media.forward.grace-seconds",
            v -> v.matches("\\d{1,4}") && Integer.parseInt(v) <= 3600),
    FORWARD_TOKEN_TTL_MINUTES("media.forward.token-ttl-minutes", "platform.setting.media.forward.token-ttl-minutes",
            v -> v.matches("\\d{1,5}") && Integer.parseInt(v) >= 1 && Integer.parseInt(v) <= 10080);

    private final String code;
    private final String label;
    /** 默认值；为空表示取配置文件里的值 */
    private final String defaultValue;
    private final boolean publicRead;
    private final boolean listed;
    private final Predicate<String> validator;

    SettingKey(String code, String label, String defaultValue, boolean publicRead, Predicate<String> validator) {
        this(code, label, defaultValue, publicRead, true, validator);
    }

    /** 有专门设置页、默认值在使用方模块配置里的项。 */
    SettingKey(String code, String label, Predicate<String> validator) {
        this(code, label, null, false, false, validator);
    }

    SettingKey(String code, String label, String defaultValue, boolean publicRead, boolean listed,
               Predicate<String> validator) {
        this.code = code;
        this.label = label;
        this.defaultValue = defaultValue;
        this.publicRead = publicRead;
        this.listed = listed;
        this.validator = validator;
    }

    /** 设置项说明，按当前语言。 */
    public String label() {
        return Messages.get(label);
    }

    public static Optional<SettingKey> ofCode(String code) {
        String c = code == null ? "" : code.trim().toLowerCase(Locale.ROOT);
        return Arrays.stream(values()).filter(k -> k.code.equals(c)).findFirst();
    }

    private static boolean bool(String v) {
        return v.equals("true") || v.equals("false");
    }

    private static boolean ipList(String v) {
        try {
            IpWhitelist.parse(v);
            return v.length() <= 512;
        } catch (BizException e) {
            return false;
        }
    }

    /** 绝对地址：协议在给定范围内、有主机名、不带账号密码和 # 片段。 */
    private static Predicate<String> url(String... schemes) {
        Set<String> allowed = Set.of(schemes);
        return v -> {
            if (v.length() > 256) {
                return false;
            }
            try {
                URI u = URI.create(v);
                return u.getScheme() != null && allowed.contains(u.getScheme().toLowerCase(Locale.ROOT))
                        && u.getHost() != null && u.getRawUserInfo() == null && u.getRawFragment() == null;
            } catch (IllegalArgumentException e) {
                return false;
            }
        };
    }
}

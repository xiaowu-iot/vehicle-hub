package io.github.xiaowuiot.vehicle.media.forward;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.RuntimeSettings;
import io.github.xiaowuiot.vehicle.core.security.IpWhitelist;
import io.github.xiaowuiot.vehicle.media.MediaProperties;
import io.github.xiaowuiot.vehicle.media.stream.StreamType;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 视频转发设置的来源：后台「视频转发」页面存的系统设置（{@link RuntimeSettings}，键 {@code media.forward.*}），
 * 没填的项用配置文件 {@code vh.media.forward.*}。没有平台角色的媒体节点只用配置文件。
 * <p>
 * 系统设置的值在保存时已经校验过；这里遇到解析不了的值仍退回配置文件的值并记日志，不让一项坏值拖垮整个转发。
 */
@Slf4j
public class ForwardSettingsSource implements Supplier<ForwardSettings> {

    /** 系统设置里的键前缀，和平台 SettingKey 里的 media.forward.* 对应。 */
    public static final String PREFIX = "media.forward.";

    private final Supplier<RuntimeSettings> settings;
    private final MediaProperties.Forward defaults;

    /** @param settings 没有平台角色时返回 null */
    public ForwardSettingsSource(Supplier<RuntimeSettings> settings, MediaProperties.Forward defaults) {
        this.settings = settings;
        this.defaults = defaults;
    }

    @Override
    public ForwardSettings get() {
        RuntimeSettings rs = settings.get();
        Function<String, Optional<String>> find = key -> rs == null ? Optional.empty()
                : rs.find(PREFIX + key).map(String::strip).filter(v -> !v.isEmpty());
        String hookIps = find.apply("hook-allowed-ips").orElse(strip(defaults.getHookAllowedIps()));
        return new ForwardSettings(
                find.apply("enabled").map(Boolean::parseBoolean).orElse(defaults.isEnabled()),
                trimSlash(find.apply("api-url").orElse(defaults.getApiUrl())),
                find.apply("api-secret").orElse(strip(defaults.getApiSecret())),
                find.apply("hook-secret").orElse(strip(defaults.getHookSecret())),
                hookIps,
                whitelist(hookIps),
                trimSlash(find.apply("hook-base-url").orElse(defaults.getHookBaseUrl())),
                find.apply("app").orElse(strip(defaults.getApp())),
                find.apply("push-url").orElse(strip(defaults.getPushUrl())),
                formats(find.apply("formats").orElse(defaults.getFormats())),
                trimSlash(find.apply("http-base-url").orElse(defaults.getHttpBaseUrl())),
                trimSlash(find.apply("rtsp-base-url").orElse(defaults.getRtspBaseUrl())),
                trimSlash(find.apply("rtmp-base-url").orElse(defaults.getRtmpBaseUrl())),
                find.apply("stream-type").flatMap(ForwardSettingsSource::streamType).orElse(defaults.getStreamType()),
                find.apply("audio").map(Boolean::parseBoolean).orElse(defaults.isAudio()),
                find.apply("grace-seconds").flatMap(v -> number(v, Duration::ofSeconds)).orElse(defaults.getGrace()),
                find.apply("token-ttl-minutes").flatMap(v -> number(v, Duration::ofMinutes))
                        .orElse(defaults.getTokenTtl()));
    }

    private static Set<ForwardFormat> formats(String text) {
        Set<ForwardFormat> out = EnumSet.noneOf(ForwardFormat.class);
        Arrays.stream(strip(text).split(",")).filter(s -> !s.isBlank()).forEach(name ->
                ForwardFormat.parse(name).ifPresentOrElse(out::add,
                        () -> log.warn("视频转发：不认识的格式 {}，已忽略", name)));
        return out;
    }

    private static IpWhitelist whitelist(String text) {
        try {
            return IpWhitelist.parse(text);
        } catch (BizException e) {
            // 白名单写错时按「谁都不放行」处理，宁可回调失败也不放开
            log.warn("视频转发：回调来源 IP 白名单格式不正确，拒绝所有回调：{}", text);
            return IpWhitelist.parse("0.0.0.0/32");
        }
    }

    private static Optional<StreamType> streamType(String v) {
        try {
            return Optional.of(StreamType.valueOf(v));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static Optional<Duration> number(String v, Function<Long, Duration> unit) {
        try {
            return Optional.of(unit.apply(Long.parseLong(v)));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    private static String trimSlash(String url) {
        return strip(url).replaceAll("/+$", "");
    }

    private static String strip(String s) {
        return s == null ? "" : s.strip();
    }
}

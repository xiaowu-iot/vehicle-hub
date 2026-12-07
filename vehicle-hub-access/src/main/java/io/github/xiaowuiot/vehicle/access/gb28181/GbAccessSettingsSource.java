package io.github.xiaowuiot.vehicle.access.gb28181;

import io.github.xiaowuiot.vehicle.access.AccessProperties;
import io.github.xiaowuiot.vehicle.core.config.RuntimeSettings;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 国标接入设置的来源：页面「国标接入」存的系统设置（键 {@code gb28181.*}）优先，没填的用 {@code vh.access.gb28181.*}。
 * 没有平台角色的接入节点只用配置文件。系统设置保存时已校验，这里解析不了的值退回配置文件的值。
 */
@Slf4j
public class GbAccessSettingsSource implements Supplier<GbAccessSettings> {

    /** 系统设置里的键前缀，和平台 SettingKey 的 gb28181.* 对应 */
    public static final String PREFIX = "gb28181.";

    private final Supplier<RuntimeSettings> runtime;
    private final AccessProperties.Gb28181 defaults;
    private final String publicHost;

    /** @param runtime 没有平台角色时返回 null */
    public GbAccessSettingsSource(Supplier<RuntimeSettings> runtime, AccessProperties.Gb28181 defaults,
                                  String publicHost) {
        this.runtime = runtime;
        this.defaults = defaults;
        this.publicHost = publicHost;
    }

    @Override
    public GbAccessSettings get() {
        RuntimeSettings rs = runtime.get();
        Function<String, Optional<String>> find = key -> rs == null ? Optional.empty()
                : rs.find(PREFIX + key).map(String::strip).filter(v -> !v.isEmpty());
        String serverId = find.apply("server-id").orElse(strip(defaults.getServerId()));
        String domain = find.apply("domain").orElse(strip(defaults.getDomain()));
        if (domain.isEmpty() && serverId.length() >= 10) {
            domain = serverId.substring(0, 10);
        }
        String host = find.apply("host").orElse(strip(defaults.getHost()));
        return new GbAccessSettings(serverId, domain, host.isEmpty() ? strip(publicHost) : host,
                find.apply("port").flatMap(GbAccessSettingsSource::number).orElse(defaults.getPort()),
                find.apply("default-password").orElse(strip(defaults.getDefaultPassword())),
                find.apply("auto-register").map(Boolean::parseBoolean).orElse(defaults.isAutoRegister()),
                find.apply("auth-algorithm").orElse(strip(defaults.getAuthAlgorithm())),
                find.apply("position-interval").flatMap(GbAccessSettingsSource::number)
                        .orElse(defaults.getPositionInterval()));
    }

    private static Optional<Integer> number(String v) {
        try {
            return Optional.of(Integer.parseInt(v));
        } catch (NumberFormatException e) {
            log.warn("国标接入设置的数值不对，用配置文件的值：{}", v);
            return Optional.empty();
        }
    }

    private static String strip(String s) {
        return s == null ? "" : s.strip();
    }
}

package io.github.xiaowuiot.vehicle.media.gb28181;

import io.github.xiaowuiot.vehicle.core.config.RuntimeSettings;
import io.github.xiaowuiot.vehicle.core.gb28181.GbMediaTarget;
import io.github.xiaowuiot.vehicle.media.MediaProperties;

import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 国标点播设置的来源：页面「国标接入」存的系统设置（{@code gb28181.media-ip}、{@code gb28181.stream-transport}、
 * {@code gb28181.domain}）优先，没填的用 {@code vh.media.gb28181.*}。
 */
public class GbMediaSettingsSource implements Supplier<GbMediaSettings> {

    private static final String PREFIX = "gb28181.";

    private final Supplier<RuntimeSettings> runtime;
    private final MediaProperties.Gb28181 defaults;
    private final String publicHost;

    public GbMediaSettingsSource(Supplier<RuntimeSettings> runtime, MediaProperties.Gb28181 defaults,
                                 String publicHost) {
        this.runtime = runtime;
        this.defaults = defaults;
        this.publicHost = publicHost;
    }

    @Override
    public GbMediaSettings get() {
        RuntimeSettings rs = runtime.get();
        Function<String, Optional<String>> find = key -> rs == null ? Optional.empty()
                : rs.find(PREFIX + key).map(String::strip).filter(v -> !v.isEmpty());
        String ip = find.apply("media-ip").orElse(strip(defaults.getMediaIp()));
        return new GbMediaSettings(defaults.isEnabled(), ip.isEmpty() ? strip(publicHost) : ip,
                transport(find.apply("stream-transport").orElse(defaults.getStreamTransport())),
                strip(defaults.getApp()).isEmpty() ? "rtp" : strip(defaults.getApp()),
                find.apply("domain").orElse(strip(defaults.getDomain())));
    }

    static GbMediaTarget.Transport transport(String v) {
        return "TCP_PASSIVE".equals(strip(v).toUpperCase(Locale.ROOT)) ? GbMediaTarget.Transport.TCP_PASSIVE
                : GbMediaTarget.Transport.UDP;
    }

    private static String strip(String s) {
        return s == null ? "" : s.strip();
    }
}

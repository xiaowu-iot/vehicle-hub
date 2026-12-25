package io.github.xiaowuiot.vehicle.media;

import io.github.xiaowuiot.vehicle.core.config.ProtocolZone;
import io.github.xiaowuiot.vehicle.core.config.RuntimeSettings;
import io.github.xiaowuiot.vehicle.core.command.CommandGateway;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubProperties;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.media.forward.ForwardHooks;
import io.github.xiaowuiot.vehicle.media.forward.ForwardManager;
import io.github.xiaowuiot.vehicle.media.forward.ForwardRelay;
import io.github.xiaowuiot.vehicle.media.forward.ForwardService;
import io.github.xiaowuiot.vehicle.media.forward.ForwardSettingsSource;
import io.github.xiaowuiot.vehicle.media.forward.ZlmClient;
import io.github.xiaowuiot.vehicle.media.cascade.ZlmCascadeMedia;
import io.github.xiaowuiot.vehicle.media.gb28181.GbMediaSettingsSource;
import io.github.xiaowuiot.vehicle.media.gb28181.GbPlayService;
import io.github.xiaowuiot.vehicle.media.ingest.IngestServer;
import io.github.xiaowuiot.vehicle.media.play.KeyFiles;
import io.github.xiaowuiot.vehicle.media.play.MediaUrls;
import io.github.xiaowuiot.vehicle.media.play.PlayTokenService;
import io.github.xiaowuiot.vehicle.media.relay.RtmpRelayListener;
import io.github.xiaowuiot.vehicle.media.stream.MediaEndpoint;
import io.github.xiaowuiot.vehicle.media.stream.StreamListener;
import io.github.xiaowuiot.vehicle.media.stream.StreamManager;
import io.github.xiaowuiot.vehicle.media.stream.StreamSignaling;
import io.github.xiaowuiot.vehicle.media.video.VideoService;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Clock;
import java.time.ZoneId;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * 媒体角色的装配：1078 收流（Netty）→ 流调度 → HTTP-FLV / 对讲（Web 端口）→ 可选 RTMP 转推、视频转发（ZLMediaKit）。
 * <p>
 * 指令网关（接入角色）用 {@link ObjectProvider} 取：媒体角色单独部署时本进程没有网关，收流、播放照常，
 * 只是开流接口会提示不可用。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnHubRole(HubRole.MEDIA)
@EnableConfigurationProperties(MediaProperties.class)
public class MediaConfiguration {

    static final String TOKEN_KEY_FILE = "media-token.key";

    @Bean
    MediaEndpoint mediaEndpoint(MediaProperties props, HubProperties hub) {
        String host = props.getPublicHost() == null || props.getPublicHost().isBlank()
                ? hub.getPublicHost() : props.getPublicHost();
        return new MediaEndpoint(host, props.getPublicPort());
    }

    @Bean
    PlayTokenService playTokenService(MediaProperties props, HubProperties hub, Clock clock) throws IOException {
        byte[] key = KeyFiles.loadOrCreate(hub.getDataDir().resolve("keys").resolve(TOKEN_KEY_FILE), 32);
        return new PlayTokenService(key, clock, props.getTokenTtl());
    }

    @Bean
    StreamSignaling streamSignaling(ObjectProvider<CommandGateway> gateway, MediaEndpoint endpoint, ProtocolZone zone,
                                    MediaProperties props) {
        return new StreamSignaling(gateway::getIfAvailable, endpoint, zone.zone(), props.getCommandTimeout(),
                task -> Thread.ofVirtual().name("vh-media-signal").start(task));
    }

    @Bean
    StreamManager streamManager(StreamSignaling signaling, Clock clock, MediaProperties props,
                                ObjectProvider<StreamListener> listeners) {
        var limits = new StreamManager.Limits(props.getIdleTimeout(), props.getPublishTimeout(), props.getMaxStreams(),
                props.getMaxViewersPerStream());
        return new StreamManager(signaling, clock, limits, listeners.orderedStream().toList());
    }

    @Bean
    IngestServer ingestServer(StreamManager streams, MediaEndpoint endpoint, MediaProperties props) {
        int playbackPort = props.getPlaybackPort() > 0 && props.getPlaybackPort() != props.getPort()
                ? props.getPlaybackPort() : 0;
        var proxy = props.getProxyProtocol();
        var proxyProtocol = proxy == null || !proxy.isEnabled() ? null
                : io.github.xiaowuiot.protocol.codec.proxy.ProxyProtocol.of(proxy.getTrustedProxies(),
                        proxy.isAllowDirect(), proxy.getHeaderTimeout() == null ? 0 : proxy.getHeaderTimeout().toMillis());
        return new IngestServer(streams, endpoint, new IngestServer.Settings(props.getBindAddress(), props.getPort(),
                playbackPort, props.getSimLength(), props.getReadTimeout(), proxyProtocol, props.isPlaybackPacing()));
    }

    @Bean
    MediaLifecycle mediaLifecycle(StreamManager streams, IngestServer ingest) {
        return new MediaLifecycle(streams, ingest);
    }

    @Bean
    VideoService videoService(StreamManager streams, StreamSignaling signaling, PlayTokenService tokens, MediaUrls urls,
                              DeviceDirectory directory, AccessGuard guard, MediaProperties props,
                              ObjectProvider<RtmpRelayListener> relay, ProtocolZone zone) {
        return new VideoService(streams, signaling, tokens, urls, directory, guard, props,
                Optional.ofNullable(relay.getIfAvailable()), zone.zone());
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(prefix = "vh.media.relay", name = "enabled", havingValue = "true")
    RtmpRelayListener rtmpRelayListener(MediaProperties props) {
        return new RtmpRelayListener(props.getRelay());
    }


    // ======================= 视频转发（ZLMediaKit） =======================

    /** 转发设置：后台页面存的系统设置优先，没有平台角色时只用 vh.media.forward.*。 */
    @Bean
    ForwardSettingsSource videoForwardSettings(MediaProperties props, ObjectProvider<RuntimeSettings> runtime) {
        return new ForwardSettingsSource(runtime::getIfAvailable, props.getForward());
    }

    @Bean(destroyMethod = "close")
    ForwardRelay videoForwardRelay(ForwardSettingsSource settings) {
        return new ForwardRelay(settings);
    }

    @Bean
    ZlmClient videoForwardZlmClient(JsonMapper json) {
        return new ZlmClient(json);
    }

    /** 持有的初始期限：等终端应答 + 等推流，之后再加宽限期。 */
    @Bean(initMethod = "start", destroyMethod = "close")
    ForwardManager videoForwardManager(StreamManager streams, ForwardRelay relay, ZlmClient zlm,
                                  ForwardSettingsSource settings, Clock clock, MediaProperties props) {
        return new ForwardManager(streams, relay, zlm, settings, clock,
                props.getCommandTimeout().plus(props.getPublishTimeout()));
    }

    @Bean
    ForwardHooks videoForwardHooks(ForwardSettingsSource settings, PlayTokenService tokens, ForwardManager manager) {
        return new ForwardHooks(settings, tokens, manager,
                task -> Thread.ofVirtual().name("vh-forward-open").start(task));
    }

    @Bean
    ForwardService videoForwardService(ForwardSettingsSource settings, ObjectProvider<RuntimeSettings> runtime,
                                  PlayTokenService tokens, ForwardManager manager, ForwardRelay relay, ZlmClient zlm,
                                  DeviceDirectory directory, AccessGuard guard, MediaProperties props,
                                  ObjectProvider<GbPlayService> gb) {
        return new ForwardService(settings, runtime.getIfAvailable() != null, tokens, manager, relay, zlm, directory,
                guard, props.getTalk(), gb::getIfAvailable);
    }


    // ======================= 国标级联 =======================

    /** 国标级联的推流：1078 流经视频转发那条链路进 ZLMediaKit，再封成 PS/RTP 推给上级国标平台。 */
    @Bean(destroyMethod = "close")
    ZlmCascadeMedia cascadeMedia(ForwardManager manager, ZlmClient zlm, ForwardSettingsSource settings,
                                 ObjectProvider<GbMediaSettingsSource> gb, HubProperties hub, Clock clock,
                                 MediaProperties props) {
        Supplier<String> mediaIp = () -> {
            GbMediaSettingsSource g = gb.getIfAvailable();
            return g != null ? g.get().mediaIp() : hub.getPublicHost();
        };
        return new ZlmCascadeMedia(manager, zlm, settings, mediaIp, clock, props.getCascadeTimeout(),
                task -> Thread.ofVirtual().name("vh-cascade-media").start(task));
    }
    /** 指标：当前流数、观看人数、入流字节（Prometheus 里用 rate() 算带宽）。 */
    @Bean
    MeterBinder mediaMeters(StreamManager streams, IngestServer ingest) {
        return registry -> {
            Gauge.builder("vh.media.streams", streams, StreamManager::streamCount)
                    .description("当前打开的视频流（含等推流的）").register(registry);
            Gauge.builder("vh.media.viewers", streams, StreamManager::viewerCount)
                    .description("当前观看人数（含对讲）").register(registry);
            FunctionCounter.builder("vh.media.ingress.bytes", ingest, IngestServer::bytesIn)
                    .baseUnit("bytes").description("1078 收流累计字节数").register(registry);
            Gauge.builder("vh.media.ingress.bitrate", streams, MediaConfiguration::ingressBitrate)
                    .baseUnit("bits/s").description("当前入流视频码率合计").register(registry);
        };
    }

    private static double ingressBitrate(StreamManager streams) {
        return streams.sessions().stream().mapToDouble(s -> s.bitrate()).sum();
    }
}

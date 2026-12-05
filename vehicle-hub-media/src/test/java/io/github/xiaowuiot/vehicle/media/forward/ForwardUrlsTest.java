package io.github.xiaowuiot.vehicle.media.forward;

import io.github.xiaowuiot.vehicle.core.security.IpWhitelist;
import io.github.xiaowuiot.vehicle.media.stream.StreamId;
import io.github.xiaowuiot.vehicle.media.stream.StreamType;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.EnumSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ForwardUrlsTest {

    private static final StreamId ID = StreamId.live("13800138000", 2);
    private static final String SECRET = "hook-secret-0123456789";

    static ForwardSettings settings(Set<ForwardFormat> formats, String httpBase, String rtspBase, String rtmpBase,
                                    String pushUrl, String hookSecret) {
        return new ForwardSettings(true, "http://10.0.0.5:8099", "api-secret", hookSecret, "", IpWhitelist.ANY,
                "http://10.0.0.1:8086", "live", pushUrl, formats, httpBase, rtspBase, rtmpBase, StreamType.SUB,
                false, Duration.ofSeconds(30), Duration.ofMinutes(60));
    }

    @Test
    void streamNameRoundTripsAndRejectsOtherNames() {
        assertThat(ForwardUrls.streamName(ID)).isEqualTo("13800138000_2");
        assertThat(ForwardUrls.parseStream("13800138000_2")).contains(ID);

        assertThat(ForwardUrls.parseStream("13800138000_0")).as("通道 0 不是视频通道").isEmpty();
        assertThat(ForwardUrls.parseStream("13800138000_256")).isEmpty();
        assertThat(ForwardUrls.parseStream("13800138000-2-live")).isEmpty();
        assertThat(ForwardUrls.parseStream("../etc_1")).isEmpty();
        assertThat(ForwardUrls.parseStream(null)).isEmpty();
    }

    @Test
    void buildsEveryEnabledFormatInAFixedOrder() {
        var s = settings(EnumSet.allOf(ForwardFormat.class), "https://media.example.com", "rtsp://media.example.com:554",
                "rtmp://media.example.com:1935", "rtmp://127.0.0.1:1935/{app}/{stream}", SECRET);

        var urls = ForwardUrls.playUrls(s, ID, "tok+/=");

        assertThat(urls.keySet()).containsExactly("flv", "ws-flv", "hls", "fmp4", "ts", "rtsp", "rtmp", "webrtc");
        assertThat(urls).containsEntry("flv", "https://media.example.com/live/13800138000_2.live.flv?token=tok%2B%2F%3D")
                .containsEntry("ws-flv", "wss://media.example.com/live/13800138000_2.live.flv?token=tok%2B%2F%3D")
                .containsEntry("hls", "https://media.example.com/live/13800138000_2/hls.m3u8?token=tok%2B%2F%3D")
                .containsEntry("fmp4", "https://media.example.com/live/13800138000_2.live.mp4?token=tok%2B%2F%3D")
                .containsEntry("ts", "https://media.example.com/live/13800138000_2.live.ts?token=tok%2B%2F%3D")
                .containsEntry("rtsp", "rtsp://media.example.com:554/live/13800138000_2?token=tok%2B%2F%3D")
                .containsEntry("rtmp", "rtmp://media.example.com:1935/live/13800138000_2?token=tok%2B%2F%3D")
                .containsEntry("webrtc", "https://media.example.com/index/api/webrtc?app=live&stream=13800138000_2"
                        + "&type=play&token=tok%2B%2F%3D");
    }

    @Test
    void formatsWithoutABaseUrlAreLeftOutAndHttpFallsBackToTheApiUrl() {
        var s = settings(EnumSet.of(ForwardFormat.FLV, ForwardFormat.RTSP, ForwardFormat.WS_FLV), "", "", "",
                "rtmp://127.0.0.1:1935/{app}/{stream}", SECRET);

        var urls = ForwardUrls.playUrls(s, ID, "t");

        assertThat(urls).containsOnlyKeys("flv", "ws-flv")
                .containsEntry("flv", "http://10.0.0.5:8099/live/13800138000_2.live.flv?token=t")
                .containsEntry("ws-flv", "ws://10.0.0.5:8099/live/13800138000_2.live.flv?token=t");
    }

    @Test
    void pushUrlCarriesAVerifiableSignature() {
        var s = settings(Set.of(), "", "", "", "rtmp://zlm:1935/{app}/{stream}", SECRET);

        String url = ForwardUrls.pushUrl(s, ID);

        assertThat(url).startsWith("rtmp://zlm:1935/live/13800138000_2?sign=");
        String sign = ForwardUrls.query(url.substring(url.indexOf('?'))).get("sign");
        assertThat(ForwardUrls.verifySign(SECRET, "live", "13800138000_2", sign)).isTrue();
        assertThat(ForwardUrls.verifySign(SECRET, "live", "13800138000_3", sign)).as("签名绑定流名").isFalse();
        assertThat(ForwardUrls.verifySign("another-secret-0123456", "live", "13800138000_2", sign)).isFalse();
        assertThat(ForwardUrls.verifySign(SECRET, "live", "13800138000_2", null)).isFalse();
        assertThat(ForwardUrls.verifySign("", "live", "13800138000_2", sign)).isFalse();

        var withQuery = settings(Set.of(), "", "", "", "rtmp://zlm/{app}/{stream}?vhost=a", SECRET);
        assertThat(ForwardUrls.pushUrl(withQuery, ID)).startsWith("rtmp://zlm/live/13800138000_2?vhost=a&sign=");
        var noSecret = settings(Set.of(), "", "", "", "rtmp://zlm/{app}/{stream}", "");
        assertThat(ForwardUrls.pushUrl(noSecret, ID)).isEqualTo("rtmp://zlm/live/13800138000_2");
    }

    @Test
    void hookUrlsAndSecretComparison() {
        var s = settings(Set.of(), "", "", "", "rtmp://zlm/{app}/{stream}", SECRET);

        assertThat(ForwardUrls.hookUrl(s, "on_play"))
                .isEqualTo("http://10.0.0.1:8086/media/forward/hook/on_play?secret=" + SECRET);
        assertThat(ForwardService.maskSecret(ForwardUrls.hookUrl(s, "on_play")))
                .isEqualTo("http://10.0.0.1:8086/media/forward/hook/on_play?secret=***");
        assertThat(ForwardUrls.secretMatches(SECRET, SECRET)).isTrue();
        assertThat(ForwardUrls.secretMatches(SECRET, "wrong")).isFalse();
        assertThat(ForwardUrls.secretMatches(SECRET, null)).isFalse();
        assertThat(ForwardUrls.secretMatches("", "")).as("没配置密钥时谁都不认").isFalse();
    }

    @Test
    void parsesHookParams() {
        assertThat(ForwardUrls.query("token=a%2Bb&vhost=__defaultVhost__&token=second&flag"))
                .containsEntry("token", "a+b").containsEntry("vhost", "__defaultVhost__").containsEntry("flag", "");
        assertThat(ForwardUrls.query("")).isEmpty();
        assertThat(ForwardUrls.query(null)).isEmpty();
        assertThat(ForwardUrls.query("token=%zz")).doesNotContainKey("token");
    }
}

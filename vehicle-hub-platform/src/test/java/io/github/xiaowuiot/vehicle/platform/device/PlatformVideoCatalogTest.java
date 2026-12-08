package io.github.xiaowuiot.vehicle.platform.device;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 国标级联目录用的视频通道数，要和视频监控页（useVideoChannels）的规则一致。
 */
class PlatformVideoCatalogTest {

    private static Terminal terminal(Integer channels, Long modelId) {
        Terminal t = new Terminal();
        t.setVideoChannels(channels);
        t.setModelId(modelId);
        return t;
    }

    @Test
    void terminalSettingWinsAndZeroMeansNoVideo() {
        Map<Long, Integer> models = Map.of(1L, 8);
        assertThat(PlatformVideoCatalog.channels(terminal(2, 1L), models)).isEqualTo(2);
        assertThat(PlatformVideoCatalog.channels(terminal(0, 1L), models)).isZero();
    }

    @Test
    void modelThenDefaultOfFour() {
        Map<Long, Integer> models = Map.of(1L, 8, 2L, 0);
        assertThat(PlatformVideoCatalog.channels(terminal(null, 1L), models)).isEqualTo(8);
        // 型号上的 0 当作没配
        assertThat(PlatformVideoCatalog.channels(terminal(null, 2L), models)).isEqualTo(4);
        assertThat(PlatformVideoCatalog.channels(terminal(null, null), models)).isEqualTo(4);
    }
}

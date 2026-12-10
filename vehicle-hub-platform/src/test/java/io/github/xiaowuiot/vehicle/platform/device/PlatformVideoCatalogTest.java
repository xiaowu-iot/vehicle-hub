package io.github.xiaowuiot.vehicle.platform.device;

import io.github.xiaowuiot.vehicle.core.video.VideoChannel;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 国标级联目录用的视频通道，要和视频监控页（useVideoChannels）的规则一致。
 */
class PlatformVideoCatalogTest {

    private static Terminal terminal(Integer channels, Long modelId) {
        Terminal t = new Terminal();
        t.setVideoChannels(channels);
        t.setModelId(modelId);
        return t;
    }

    private static TerminalModel model(int channels, String list) {
        TerminalModel m = new TerminalModel();
        m.setVideoChannels(channels);
        m.setVideoChannelList(list);
        return m;
    }

    private static List<Integer> nos(List<VideoChannel> channels) {
        return channels.stream().map(VideoChannel::no).toList();
    }

    @Test
    void terminalSettingWinsAndZeroMeansNoVideo() {
        Map<Long, TerminalModel> models = Map.of(1L, model(8, null));
        assertThat(nos(PlatformVideoCatalog.channels(terminal(2, 1L), models))).containsExactly(1, 2);
        assertThat(PlatformVideoCatalog.channels(terminal(0, 1L), models)).isEmpty();
    }

    @Test
    void modelThenDefaultOfFour() {
        Map<Long, TerminalModel> models = Map.of(1L, model(8, null), 2L, model(0, null));
        assertThat(PlatformVideoCatalog.channels(terminal(null, 1L), models)).hasSize(8);
        // 型号上的 0 当作没配
        assertThat(nos(PlatformVideoCatalog.channels(terminal(null, 2L), models))).containsExactly(1, 2, 3, 4);
        assertThat(nos(PlatformVideoCatalog.channels(terminal(null, null), models))).containsExactly(1, 2, 3, 4);
    }

    @Test
    void channelListSkipsNumbersAndMarksPtz() {
        Terminal t = terminal(4, null);
        t.setVideoChannelList("1,2,3,5:ptz");
        assertThat(PlatformVideoCatalog.channels(t, Map.of())).containsExactly(new VideoChannel(1, false),
                new VideoChannel(2, false), new VideoChannel(3, false), new VideoChannel(5, true));

        // 终端没配，按型号上的列表
        Map<Long, TerminalModel> models = Map.of(1L, model(2, "1,6:ptz"));
        assertThat(PlatformVideoCatalog.channels(terminal(null, 1L), models))
                .containsExactly(new VideoChannel(1, false), new VideoChannel(6, true));
    }
}

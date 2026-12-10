package io.github.xiaowuiot.vehicle.core.video;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class VideoChannelTest {

    @Test
    void formatAndParseRoundTrip() {
        List<VideoChannel> channels = List.of(new VideoChannel(5, true), new VideoChannel(1, false),
                new VideoChannel(3, false), new VideoChannel(2, false));
        String text = VideoChannel.format(channels);
        assertThat(text).isEqualTo("1,2,3,5:ptz");
        assertThat(VideoChannel.parse(text)).containsExactly(new VideoChannel(1, false), new VideoChannel(2, false),
                new VideoChannel(3, false), new VideoChannel(5, true));
    }

    @Test
    void normalizeDropsDuplicatesAndOutOfRange() {
        List<VideoChannel> out = VideoChannel.normalize(List.of(new VideoChannel(6, false), new VideoChannel(6, true),
                new VideoChannel(0, false), new VideoChannel(256, false), new VideoChannel(1, false)));
        assertThat(out).containsExactly(new VideoChannel(1, false), new VideoChannel(6, true));
    }

    @Test
    void parseSkipsGarbageAndKeepsNullDistinctFromEmpty() {
        assertThat(VideoChannel.parse(null)).isNull();
        assertThat(VideoChannel.parse("")).isEmpty();
        assertThat(VideoChannel.parse(" 1, x, 6 :PTZ ,,0")).containsExactly(new VideoChannel(1, false),
                new VideoChannel(6, true));
    }

    @Test
    void rangeIsOneToN() {
        assertThat(VideoChannel.range(3)).extracting(VideoChannel::no).containsExactly(1, 2, 3);
        assertThat(VideoChannel.range(0)).isEmpty();
    }
}

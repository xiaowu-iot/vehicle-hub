package io.github.xiaowuiot.vehicle.media.video;

import io.github.xiaowuiot.protocol.jt1078.Jt1078Bodies;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RecordingMapperTest {

    private final RecordingMapper mapper = new RecordingMapper(ZoneId.of("Asia/Shanghai"));

    @Test
    void mapsProtocolLibraryResourceListInTerminalLocalTime() {
        var later = new Jt1078Bodies.Resource(1, LocalDateTime.parse("2026-12-04T10:00:00"),
                LocalDateTime.parse("2026-12-04T10:05:00"), 0, 2, 1, 1, 1_000_000);
        var earlier = new Jt1078Bodies.Resource(1, LocalDateTime.parse("2026-12-04T09:00:00"),
                LocalDateTime.parse("2026-12-04T09:05:00"), 4, 0, 1, 1, 2_000_000);

        var list = mapper.map(new Jt1078Bodies.ResourceList(7, List.of(later, earlier)));

        assertThat(list).extracting(VideoDtos.Recording::start)
                .containsExactly(Instant.parse("2026-12-04T01:00:00Z"), Instant.parse("2026-12-04T02:00:00Z"));
        assertThat(list.getFirst().alarmFlags()).isEqualTo(4);
        assertThat(list.getFirst().size()).isEqualTo(2_000_000);
    }

    @Test
    void mapsGenericMapsWithBcdTimes() {
        var body = Map.of("items", List.of(Map.of("channel", 2, "startTime", "261204080000", "endTime", "261204081000",
                "avType", 2, "streamType", 1, "storageType", 1, "size", 42L)));

        var list = mapper.map(body);

        assertThat(list).singleElement().satisfies(r -> {
            assertThat(r.channel()).isEqualTo(2);
            assertThat(r.start()).isEqualTo(Instant.parse("2026-12-04T00:00:00Z"));
            assertThat(r.end()).isEqualTo(Instant.parse("2026-12-04T00:10:00Z"));
            assertThat(r.mediaType()).isEqualTo(2);
            assertThat(r.size()).isEqualTo(42);
        });
    }

    @Test
    void unknownOrEmptyBodiesGiveEmptyList() {
        assertThat(mapper.map(null)).isEmpty();
        assertThat(mapper.map("whatever")).isEmpty();
        assertThat(mapper.map(List.of())).isEmpty();
    }
}

package io.github.xiaowuiot.vehicle.access.rawlog;

import io.github.xiaowuiot.vehicle.core.device.Protocol;
import io.github.xiaowuiot.vehicle.core.device.RawMessageLog.Direction;
import io.github.xiaowuiot.vehicle.core.device.RawMessageLog.RawMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class InMemoryRawMessageLogTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-04T02:00:00Z"), ZoneOffset.UTC);

    @TempDir
    Path dir;

    private static byte[] frame(int size) {
        byte[] b = new byte[size];
        for (int i = 0; i < size; i++) {
            b[i] = (byte) i;
        }
        return b;
    }

    @Test
    void keepsOnlyTheLatestNPerTerminalNewestFirst() {
        InMemoryRawMessageLog log = new InMemoryRawMessageLog(5, 100, 1024, null, CLOCK);
        IntStream.range(0, 12).forEach(i -> log.record("T1", Direction.UP, Protocol.JT808, i, frame(4), null));

        List<RawMessage> recent = log.recent("T1", 100);

        assertThat(recent).extracting(RawMessage::messageId).containsExactly(11, 10, 9, 8, 7);
        assertThat(log.recent("T1", 2)).extracting(RawMessage::messageId).containsExactly(11, 10);
        assertThat(log.recent("unknown", 10)).isEmpty();
    }

    @Test
    void terminalCountIsBounded() {
        InMemoryRawMessageLog log = new InMemoryRawMessageLog(5, 10, 1024, null, CLOCK);
        IntStream.range(0, 1000).forEach(i -> log.record("T" + i, Direction.UP, Protocol.JT808, 0x0200, frame(4), null));

        assertThat(log.terminals()).isLessThanOrEqualTo(10);
    }

    @Test
    void longFramesAreTruncated() {
        InMemoryRawMessageLog log = new InMemoryRawMessageLog(5, 10, 16, null, CLOCK);
        log.record("T1", Direction.DOWN, Protocol.JT808, 0x8108, frame(1000), "测试");

        RawMessage m = log.recent("T1", 1).getFirst();
        assertThat(m.hex()).hasSize(16 * 2 + 3).endsWith("...").startsWith("000102");
        assertThat(m.direction()).isEqualTo(Direction.DOWN);
        assertThat(m.problem()).isEqualTo("测试");
        assertThat(m.time()).isEqualTo(CLOCK.instant());
    }

    @Test
    void captureWritesFullFramesToFile() throws Exception {
        CaptureWriter capture = new CaptureWriter(dir, ZoneId.of("Asia/Shanghai"), 100);
        try (InMemoryRawMessageLog log = new InMemoryRawMessageLog(5, 10, 16, capture, CLOCK)) {
            log.record("13800138000", Direction.UP, Protocol.JT808, 0x0200, frame(4), null);
            log.setCapture("13800138000", true);
            assertThat(log.capturing("13800138000")).isTrue();
            log.record("13800138000", Direction.UP, Protocol.JT808, 0x0200, frame(40), null);
            log.record("13800138000", Direction.DOWN, Protocol.JT808, 0x8001, frame(5), null);
            log.record("other", Direction.UP, Protocol.JT808, 0x0200, frame(5), null);

            Path file = dir.resolve("13800138000-20261204.log");
            await().atMost(Duration.ofSeconds(5)).until(() -> Files.exists(file) && Files.readAllLines(file).size() == 2);
            List<String> lines = Files.readAllLines(file);
            assertThat(lines.getFirst()).contains("UP 0x0200").doesNotContain("...");
            assertThat(lines.get(1)).contains("DOWN 0x8001");

            log.setCapture("13800138000", false);
            assertThat(log.capturing("13800138000")).isFalse();
        }
        assertThat(dir.resolve("other-20261204.log")).doesNotExist();
    }
}

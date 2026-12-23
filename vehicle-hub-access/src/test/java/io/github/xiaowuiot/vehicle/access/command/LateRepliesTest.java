package io.github.xiaowuiot.vehicle.access.command;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class LateRepliesTest {

    private static final int START_LIVE = 0x9101;

    private Instant now = Instant.parse("2026-12-10T08:00:00Z");
    private final Clock clock = new Clock() {
        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    };
    private final LateReplies late = new LateReplies(clock);

    @Test
    void replyAfterTimeoutIsReportedOnce() {
        late.sending("13800000001", START_LIVE);
        late.timedOut("13800000001", START_LIVE, "实时音视频", Duration.ofSeconds(10));
        now = now.plusMillis(300);

        assertThat(late.onGeneralReply("13800000001", START_LIVE, 1)).isTrue();
        // 同一条应答重复到达、别的终端、别的指令都不算
        assertThat(late.onGeneralReply("13800000001", START_LIVE, 1)).isFalse();
        assertThat(late.onGeneralReply("13800000002", START_LIVE, 1)).isFalse();
        assertThat(late.size()).isZero();
    }

    @Test
    void replyToCommandThatDidNotTimeOutIsIgnored() {
        late.sending("13800000001", START_LIVE);
        assertThat(late.onGeneralReply("13800000001", START_LIVE, 0)).isFalse();
    }

    @Test
    void resendingOrWaitingTooLongDropsTheRecord() {
        late.timedOut("13800000001", START_LIVE, "实时音视频", Duration.ofSeconds(10));
        late.sending("13800000001", START_LIVE);
        assertThat(late.onGeneralReply("13800000001", START_LIVE, 0)).isFalse();

        late.timedOut("13800000001", START_LIVE, "实时音视频", Duration.ofSeconds(10));
        now = now.plus(Duration.ofMinutes(6));
        assertThat(late.onGeneralReply("13800000001", START_LIVE, 0)).isFalse();
    }

    @Test
    void lateResourceListIsReported() {
        late.timedOut("13800000001", 0x9205, "查询录像", Duration.ofSeconds(15));
        now = now.plusSeconds(3);
        assertThat(late.onReply("13800000001", 0x9205, "录像列表 2 段")).isTrue();
        assertThat(late.onReply("13800000001", 0x9205, "录像列表 2 段")).isFalse();
    }

    @Test
    void resultNames() {
        assertThat(LateReplies.resultName(1)).isEqualTo("失败");
        assertThat(LateReplies.resultName(3)).isEqualTo("不支持");
        assertThat(LateReplies.resultName(9)).isEqualTo("结果 9");
    }
}

package io.github.xiaowuiot.vehicle.integration.push;

import io.github.xiaowuiot.vehicle.integration.TestSupport;
import io.github.xiaowuiot.vehicle.integration.TestSupport.MutableClock;
import io.github.xiaowuiot.vehicle.integration.push.outbox.JdbcOutboxStore;
import io.github.xiaowuiot.vehicle.integration.push.outbox.OutboxStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;

class JdbcOutboxStoreTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-04T00:00:00Z"));
    private JdbcOutboxStore store;
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        jdbc = TestSupport.database();
        store = new JdbcOutboxStore(jdbc, clock);
    }

    static PushMessage message(long id, long target) {
        return new PushMessage(id, target, 5L, "location", "13800138000", 100L, Instant.parse("2026-12-04T00:00:00.123Z"),
                "{\"id\":\"" + id + "\"}", 0);
    }

    @Test
    void claimsOnlyDueAndUnleasedRowsInIdOrder() {
        store.save(List.of(
                OutboxStore.Entry.pending(message(3, 1), clock.instant(), "e"),
                OutboxStore.Entry.pending(message(1, 1), clock.instant(), "e"),
                OutboxStore.Entry.pending(message(2, 1), clock.instant().plusSeconds(60), "later"),
                OutboxStore.Entry.pending(message(4, 2), clock.instant(), "other target"),
                OutboxStore.Entry.dead(message(5, 1), "rejected")));

        List<PushMessage> claimed = store.claimDue(1, clock.instant(), 10, Duration.ofMinutes(2));
        assertThat(claimed).extracting(PushMessage::id).containsExactly(1L, 3L);
        assertThat(claimed.getFirst().occurredAt()).isEqualTo(Instant.parse("2026-12-04T00:00:00.123Z"));
        assertThat(claimed.getFirst().vehicleId()).isEqualTo(100L);
        // 租约期内别的节点取不到
        assertThat(store.claimDue(1, clock.instant(), 10, Duration.ofMinutes(2))).isEmpty();
        // 租约过期（节点挂了）后能重新取到
        clock.advance(Duration.ofMinutes(3));
        assertThat(store.claimDue(1, clock.instant(), 10, Duration.ofMinutes(2))).extracting(PushMessage::id)
                .containsExactly(1L, 2L, 3L);
        assertThat(store.countPending(1)).isEqualTo(3);
        assertThat(store.countDead(1L)).isEqualTo(1);
    }

    @Test
    void rescheduleDeleteAndDeadLetters() {
        store.save(List.of(OutboxStore.Entry.pending(message(1, 1), clock.instant(), null),
                OutboxStore.Entry.pending(message(2, 1), clock.instant(), null)));
        store.claimDue(1, clock.instant(), 10, Duration.ofMinutes(2));
        store.reschedule(1, 3, clock.instant().plusSeconds(30), "HTTP 500");
        store.delete(List.of(2L));
        assertThat(store.claimDue(1, clock.instant(), 10, Duration.ofMinutes(2))).isEmpty();
        clock.advance(Duration.ofSeconds(31));
        List<PushMessage> again = store.claimDue(1, clock.instant(), 10, Duration.ofMinutes(2));
        assertThat(again).singleElement().satisfies(m -> assertThat(m.attempts()).isEqualTo(3));

        store.markDead(1, 10, "HTTP 500");
        assertThat(store.countPending(1)).isZero();
        var page = store.deadLetters(1L, null, null, 1, 20);
        assertThat(page.total()).isEqualTo(1);
        assertThat(page.items().getFirst().lastError()).isEqualTo("HTTP 500");
        assertThat(page.items().getFirst().attempts()).isEqualTo(10);

        assertThat(store.redeliver(1, clock.instant())).isTrue();
        assertThat(store.redeliver(1, clock.instant())).isFalse();
        assertThat(store.claimDue(1, clock.instant(), 10, Duration.ofMinutes(2)))
                .singleElement().satisfies(m -> assertThat(m.attempts()).isZero());
    }

    @Test
    void redeliverByTimeRange() {
        LongStream.rangeClosed(1, 5).forEach(i -> {
            store.save(List.of(OutboxStore.Entry.dead(message(i, 1), "x")));
            clock.advance(Duration.ofMinutes(10));
        });
        // 第 2、3 条（00:10、00:20 进死信）
        Instant from = Instant.parse("2026-12-04T00:05:00Z");
        Instant to = Instant.parse("2026-12-04T00:25:00Z");
        assertThat(store.deadLetters(null, from, to, 1, 10).total()).isEqualTo(2);
        assertThat(store.redeliver(1L, from, to, clock.instant())).isEqualTo(2);
        assertThat(store.countDead(1L)).isEqualTo(3);
        assertThat(store.countPending(1)).isEqualTo(2);
        assertThat(store.deleteByTarget(1)).isEqualTo(5);
    }

    @Test
    void minuteStatsAccumulateAcrossFlushes() {
        PushStatStore stats = new PushStatStore(jdbc);
        Instant minute = Instant.parse("2026-12-04T00:01:00Z");
        stats.add(1, minute, new TargetStats.Delta(10, 2, 1, 3, 500, 12, 40), clock.instant());
        stats.add(1, minute, new TargetStats.Delta(5, 0, 0, 0, 100, 5, 10), clock.instant());
        var rows = stats.query(1, minute.minusSeconds(60), minute.plusSeconds(60));
        assertThat(rows).singleElement().satisfies(m -> {
            assertThat(m.success()).isEqualTo(15);
            assertThat(m.failure()).isEqualTo(2);
            assertThat(m.maxBacklog()).isEqualTo(40);
            assertThat(m.avgLatencyMs()).isEqualTo(600 / 17.0);
        });
        assertThat(stats.purgeBefore(minute.plusSeconds(1))).isEqualTo(1);
    }
}

package io.github.xiaowuiot.vehicle.integration.push;

import io.github.xiaowuiot.vehicle.integration.IntegrationProperties;
import io.github.xiaowuiot.vehicle.integration.TestSupport;
import io.github.xiaowuiot.vehicle.integration.push.deliver.Deliverer;
import io.github.xiaowuiot.vehicle.integration.push.outbox.JdbcOutboxStore;
import io.github.xiaowuiot.vehicle.integration.push.outbox.OutboxWriter;
import io.github.xiaowuiot.vehicle.integration.support.Backoff;
import io.github.xiaowuiot.vehicle.integration.support.CircuitBreaker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class TargetChannelTest {

    private static final long TARGET = 1;

    private JdbcOutboxStore outbox;
    private OutboxWriter writer;
    private IntegrationProperties.Push props;
    private TargetChannel.Context ctx;
    private final List<TargetChannel> channels = new ArrayList<>();

    /** 可编排的投递器：按条判定成败，记下成功送达的消息 ID。 */
    static final class ScriptedDeliverer implements Deliverer {
        final List<Long> delivered = new CopyOnWriteArrayList<>();
        final int maxBatch;
        volatile Function<PushMessage, Result> behaviour = m -> null;

        ScriptedDeliverer(int maxBatch) {
            this.maxBatch = maxBatch;
        }

        @Override
        public int maxBatch() {
            return maxBatch;
        }

        @Override
        public Result deliver(List<PushMessage> batch) {
            int ok = 0;
            for (PushMessage m : batch) {
                Result r = behaviour.apply(m);
                if (r != null) {
                    return Result.failure(ok, r.error(), r.retryable(), Duration.ofMillis(1));
                }
                delivered.add(m.id());
                ok++;
            }
            return Result.success(ok, Duration.ofMillis(1));
        }
    }

    @BeforeEach
    void setUp() {
        outbox = new JdbcOutboxStore(TestSupport.database(), Clock.systemUTC());
        writer = new OutboxWriter(outbox, 1000);
        props = TestSupport.fastPush();
        ctx = new TargetChannel.Context(props, outbox, writer,
                Backoff.exponential(props.getBackoffInitial(), props.getBackoffMax()), Clock.systemUTC(),
                new SimpleMeterRegistry());
        writer.onWritten(() -> channels.forEach(TargetChannel::hintOutbox));
    }

    @AfterEach
    void tearDown() {
        channels.forEach(TargetChannel::close);
        writer.close();
    }

    private TargetChannel channel(Deliverer d, int maxAttempts) {
        TargetChannel c = new TargetChannel(new TargetChannel.Settings(TARGET, "t", "webhook", 0, maxAttempts, 0), d, ctx);
        channels.add(c);
        return c;
    }

    private static List<PushMessage> messages(int n) {
        List<PushMessage> list = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            list.add(new PushMessage(i, TARGET, 1L, "location", "13800138000", null, Instant.now(), "{\"id\":\"" + i + "\"}", 0));
        }
        return list;
    }

    @Test
    void deliversInOrderWhenHealthy() {
        ScriptedDeliverer d = new ScriptedDeliverer(10);
        TargetChannel c = channel(d, 5);
        messages(200).forEach(c::offer);
        await().atMost(Duration.ofSeconds(10)).until(() -> d.delivered.size() == 200);
        assertThat(d.delivered).isSorted();
        assertThat(c.stats().success()).isEqualTo(200);
        assertThat(outbox.countPending(TARGET)).isZero();
    }

    @Test
    void outageSpillsToOutboxThenRecoversWithoutLossOrDuplicates() {
        ScriptedDeliverer d = new ScriptedDeliverer(5);
        AtomicBoolean down = new AtomicBoolean(true);
        d.behaviour = m -> down.get() ? Deliverer.Result.failure(0, "HTTP 503", true, Duration.ZERO) : null;
        TargetChannel c = channel(d, 1000);
        messages(60).forEach(c::offer);

        // 目标挂着：熔断打开，消息转存 outbox
        await().atMost(Duration.ofSeconds(10)).until(() -> c.breaker().state() != CircuitBreaker.State.CLOSED
                && outbox.countPending(TARGET) > 0);
        assertThat(d.delivered).isEmpty();
        assertThat(c.lastError()).contains("503");

        down.set(false);
        await().atMost(Duration.ofSeconds(15)).until(() -> d.delivered.size() >= 60 && outbox.countPending(TARGET) == 0);
        assertThat(d.delivered).hasSize(60);
        assertThat(new HashSet<>(d.delivered)).hasSize(60);
        assertThat(c.breaker().state()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(c.stats().spilled()).isPositive();
    }

    @Test
    void rejectedMessageGoesToDeadLetterAndCanBeRedelivered() {
        ScriptedDeliverer d = new ScriptedDeliverer(1);
        AtomicBoolean reject = new AtomicBoolean(true);
        d.behaviour = m -> m.id() == 7 && reject.get() ? Deliverer.Result.failure(0, "HTTP 400", false, Duration.ZERO) : null;
        TargetChannel c = channel(d, 5);
        messages(10).forEach(c::offer);
        await().atMost(Duration.ofSeconds(10)).until(() -> d.delivered.size() == 9 && outbox.countDead(TARGET) == 1);
        var dead = outbox.deadLetters(TARGET, null, null, 1, 10).items().getFirst();
        assertThat(dead.id()).isEqualTo(7);
        assertThat(dead.lastError()).isEqualTo("HTTP 400");

        // 接收方修好了，页面上点「重新投递」
        reject.set(false);
        assertThat(outbox.redeliver(7, Instant.now())).isTrue();
        c.hintOutbox();
        await().atMost(Duration.ofSeconds(10)).until(() -> d.delivered.contains(7L));
        assertThat(outbox.countDead(TARGET)).isZero();
        assertThat(d.delivered).hasSize(10).doesNotHaveDuplicates();
    }

    @Test
    void exceedingMaxAttemptsEndsInDeadLetters() {
        ScriptedDeliverer d = new ScriptedDeliverer(1);
        d.behaviour = m -> Deliverer.Result.failure(0, "connect refused", true, Duration.ZERO);
        TargetChannel c = channel(d, 3);
        messages(3).forEach(c::offer);
        await().atMost(Duration.ofSeconds(20)).until(() -> outbox.countDead(TARGET) == 3);
        assertThat(outbox.countPending(TARGET)).isZero();
        assertThat(outbox.deadLetters(TARGET, null, null, 1, 10).items())
                .allSatisfy(x -> assertThat(x.attempts()).isGreaterThanOrEqualTo(3));
    }

    @Test
    void closeHandsQueuedMessagesToOutbox() {
        ScriptedDeliverer d = new ScriptedDeliverer(1);
        d.behaviour = m -> {
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        };
        TargetChannel c = channel(d, 5);
        messages(30).forEach(c::offer);
        channels.remove(c);
        c.close();
        writer.flush();
        await().atMost(Duration.ofSeconds(5)).until(() -> d.delivered.size() + outbox.countPending(TARGET) == 30);
        List<Long> all = new ArrayList<>(d.delivered);
        all.addAll(outbox.claimDue(TARGET, Instant.now().plusSeconds(1), 100, Duration.ofMinutes(1)).stream()
                .map(PushMessage::id).toList());
        Collections.sort(all);
        assertThat(all).hasSize(30).doesNotHaveDuplicates();
    }
}

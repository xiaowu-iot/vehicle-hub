package io.github.xiaowuiot.vehicle.core.event;

import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.device.Protocol;
import io.github.xiaowuiot.vehicle.core.model.Position;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalEventBusTest {

    private final LocalEventBus bus = new LocalEventBus();

    @AfterEach
    void tearDown() {
        bus.close();
    }

    @Test
    void deliversOnlySubscribedTypes() throws Exception {
        List<HubEvent> got = new CopyOnWriteArrayList<>();
        CountDownLatch latch = new CountDownLatch(1);
        bus.subscribe(EventBus.Spec.of("loc", EventType.LOCATION), e -> {
            got.add(e);
            latch.countDown();
        });

        bus.publish(offline("T1"));
        bus.publish(location("T1", 1));

        assertThat(latch.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(got).singleElement().isInstanceOf(HubEvent.LocationReported.class);
        assertThat(bus.hasSubscribers(EventType.LOCATION)).isTrue();
        assertThat(bus.hasSubscribers(EventType.RAW_FRAME)).isFalse();
    }

    @Test
    void keepsPerTerminalOrderAcrossPartitions() throws Exception {
        int terminals = 8;
        int perTerminal = 500;
        Map<String, List<Integer>> seen = new ConcurrentHashMap<>();
        CountDownLatch latch = new CountDownLatch(terminals * perTerminal);
        bus.subscribe(EventBus.Spec.of("order", EventType.LOCATION).partitions(4), e -> {
            var l = (HubEvent.LocationReported) e;
            seen.computeIfAbsent(l.device().terminalId(), k -> new CopyOnWriteArrayList<>())
                    .add(l.position().altitude());
            latch.countDown();
        });

        for (int i = 0; i < perTerminal; i++) {
            for (int t = 0; t < terminals; t++) {
                bus.publish(location("T" + t, i));
            }
        }

        assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        seen.values().forEach(seq -> assertThat(seq).isSorted().hasSize(perTerminal));
    }

    @Test
    void dropsWhenQueueIsFullInsteadOfBlockingPublisher() throws Exception {
        CountDownLatch block = new CountDownLatch(1);
        AtomicInteger handled = new AtomicInteger();
        var sub = bus.subscribe(EventBus.Spec.of("slow", EventType.LOCATION).capacity(10), e -> {
            block.await();
            handled.incrementAndGet();
        });

        long start = System.nanoTime();
        for (int i = 0; i < 1000; i++) {
            bus.publish(location("T1", i));
        }
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));
        assertThat(sub.stats().dropped()).isGreaterThan(900);

        block.countDown();
        sub.close(Duration.ofSeconds(2));
        assertThat(handled.get()).isLessThanOrEqualTo(11);
    }

    @Test
    void batchesEvents() throws Exception {
        List<Integer> sizes = new CopyOnWriteArrayList<>();
        AtomicInteger total = new AtomicInteger();
        CountDownLatch gate = new CountDownLatch(1);
        bus.subscribeBatch(EventBus.Spec.of("batch", EventType.LOCATION).maxBatch(100), events -> {
            gate.await();
            sizes.add(events.size());
            total.addAndGet(events.size());
        });

        for (int i = 0; i < 301; i++) {
            bus.publish(location("T1", i));
        }
        gate.countDown();

        long deadline = System.currentTimeMillis() + 3000;
        while (total.get() < 301 && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
        assertThat(total.get()).isEqualTo(301);
        assertThat(sizes).allMatch(s -> s <= 100);
        assertThat(sizes.size()).isLessThan(301);
    }

    @Test
    void handlerFailureDoesNotStopSubscriber() throws Exception {
        CountDownLatch latch = new CountDownLatch(2);
        var sub = bus.subscribe(EventBus.Spec.of("flaky", EventType.LOCATION), e -> {
            latch.countDown();
            throw new IllegalStateException("boom");
        });
        bus.publish(location("T1", 1));
        bus.publish(location("T1", 2));
        assertThat(latch.await(2, TimeUnit.SECONDS)).isTrue();
        Thread.sleep(50);
        assertThat(sub.stats().failed()).isEqualTo(2);
    }

    @Test
    void rejectsDuplicateSubscriberName() {
        bus.subscribe(EventBus.Spec.of("dup"), e -> {
        });
        assertThatThrownBy(() -> bus.subscribe(EventBus.Spec.of("dup"), e -> {
        })).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void closedSubscriberStopsReceiving() throws Exception {
        AtomicInteger count = new AtomicInteger();
        var sub = bus.subscribe(EventBus.Spec.of("closing", EventType.LOCATION), e -> count.incrementAndGet());
        sub.close(Duration.ofSeconds(1));
        bus.publish(location("T1", 1));
        Thread.sleep(50);
        assertThat(count.get()).isZero();
        assertThat(bus.hasSubscribers(EventType.LOCATION)).isFalse();
    }

    private static HubEvent location(String terminal, int seq) {
        Position p = Position.builder().lng(114.05).lat(22.54).altitude(seq).gpsTime(Instant.now()).build();
        return new HubEvent.LocationReported(DeviceRef.unregistered(terminal), p, false, Instant.now());
    }

    private static HubEvent offline(String terminal) {
        return new HubEvent.DeviceDisconnected(DeviceRef.unregistered(terminal), Protocol.JT808, "test", Instant.now());
    }
}

package io.github.xiaowuiot.vehicle.integration.support;

import io.github.xiaowuiot.vehicle.integration.TestSupport.MutableClock;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class ResilienceTest {

    @Test
    void backoffGrowsExponentiallyAndIsCapped() {
        Backoff b = Backoff.exponential(Duration.ofSeconds(1), Duration.ofSeconds(30)).withoutJitter();
        assertThat(b.delay(1)).isEqualTo(Duration.ofSeconds(1));
        assertThat(b.delay(2)).isEqualTo(Duration.ofSeconds(2));
        assertThat(b.delay(5)).isEqualTo(Duration.ofSeconds(16));
        assertThat(b.delay(6)).isEqualTo(Duration.ofSeconds(30));
        // 次数很大也不溢出
        assertThat(b.delay(10_000)).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void backoffJitterStaysWithinBounds() {
        Backoff b = Backoff.exponential(Duration.ofSeconds(10), Duration.ofMinutes(10));
        Random random = new Random(42);
        for (int i = 0; i < 1000; i++) {
            long ms = b.delay(1, random).toMillis();
            assertThat(ms).isBetween(8_000L, 12_000L);
        }
    }

    @Test
    void breakerOpensAfterThresholdAndProbesAfterCoolDown() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-04T00:00:00Z"));
        CircuitBreaker breaker = new CircuitBreaker(3, Duration.ofSeconds(30), Duration.ofMinutes(5), clock);

        for (int i = 0; i < 2; i++) {
            assertThat(breaker.tryAcquire()).isTrue();
            breaker.onFailure();
        }
        assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.CLOSED);
        breaker.onFailure();
        assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(breaker.tryAcquire()).isFalse();
        assertThat(breaker.remainingOpen()).isEqualTo(Duration.ofSeconds(30));

        clock.advance(Duration.ofSeconds(30));
        // 半开：只放一个探测
        assertThat(breaker.tryAcquire()).isTrue();
        assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
        assertThat(breaker.tryAcquire()).isFalse();

        // 探测失败：再次熔断，暂停时长翻倍
        breaker.onFailure();
        assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(breaker.remainingOpen()).isEqualTo(Duration.ofSeconds(60));

        clock.advance(Duration.ofSeconds(60));
        assertThat(breaker.tryAcquire()).isTrue();
        breaker.onSuccess();
        assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(breaker.snapshot().consecutiveFailures()).isZero();
    }

    @Test
    void breakerOpenDurationIsCapped() {
        MutableClock clock = new MutableClock(Instant.EPOCH);
        CircuitBreaker breaker = new CircuitBreaker(1, Duration.ofSeconds(30), Duration.ofMinutes(2), clock);
        for (int i = 0; i < 10; i++) {
            breaker.onFailure();
            clock.advance(breaker.remainingOpen());
            breaker.tryAcquire();
        }
        breaker.onFailure();
        assertThat(breaker.remainingOpen()).isEqualTo(Duration.ofMinutes(2));
    }

    @Test
    void rateLimiterSpacesOutPermits() {
        AtomicLong nanos = new AtomicLong();
        RateLimiter limiter = new RateLimiter(10, nanos::get);
        // 桶里一开始有一秒的量
        for (int i = 0; i < 10; i++) {
            assertThat(limiter.reserve(1)).isZero();
        }
        long wait = limiter.reserve(1);
        assertThat(wait).isCloseTo(TimeUnit.MILLISECONDS.toNanos(100), within(10L));
        // 透支后排队：再要一个要等 200ms
        assertThat(limiter.reserve(1)).isCloseTo(TimeUnit.MILLISECONDS.toNanos(200), within(10L));
        nanos.addAndGet(TimeUnit.SECONDS.toNanos(10));
        assertThat(limiter.reserve(5)).isZero();
        assertThat(RateLimiter.of(0).unlimited()).isTrue();
    }

    @Test
    void recentErrorsKeepsNewestFirst() {
        RecentErrors errors = new RecentErrors(3);
        for (int i = 1; i <= 5; i++) {
            errors.add(Instant.EPOCH.plusSeconds(i), "m" + i, "e" + i);
        }
        assertThat(errors.list()).extracting(RecentErrors.Entry::subject).containsExactly("m5", "m4", "m3");
    }
}

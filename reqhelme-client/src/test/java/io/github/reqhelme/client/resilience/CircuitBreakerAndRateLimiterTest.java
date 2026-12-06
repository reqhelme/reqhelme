package io.github.reqhelme.client.resilience;

import io.github.reqhelme.core.MonotonicClock;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class CircuitBreakerAndRateLimiterTest {

    private final AtomicLong nanos = new AtomicLong(1_000_000);
    private final MonotonicClock clock = nanos::get;

    private void advance(Duration d) {
        nanos.addAndGet(d.toNanos());
    }

    private CircuitBreaker breaker() {
        return new CircuitBreaker("test", CircuitBreakerPolicy.defaults().window(10, 4)
                .openDuration(Duration.ofSeconds(30)).halfOpenCalls(2), clock);
    }

    @Test
    void opensAtThresholdAfterMinimumCalls() {
        CircuitBreaker breaker = breaker();
        for (int i = 0; i < 3; i++) {
            assertThat(breaker.tryAcquire()).isTrue();
            breaker.onFailure(0);
        }
        assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(breaker.tryAcquire()).isTrue();
        breaker.onFailure(0);
        assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(breaker.tryAcquire()).isFalse();
    }

    @Test
    void halfOpenAllowsLimitedTrialsThenCloses() {
        CircuitBreaker breaker = breaker();
        for (int i = 0; i < 4; i++) {
            breaker.tryAcquire();
            breaker.onFailure(0);
        }
        advance(Duration.ofSeconds(31));
        assertThat(breaker.tryAcquire()).isTrue();
        assertThat(breaker.tryAcquire()).isTrue();
        assertThat(breaker.tryAcquire()).isFalse();
        breaker.onSuccess(0);
        breaker.onSuccess(0);
        assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void failedTrialReopens() {
        CircuitBreaker breaker = breaker();
        for (int i = 0; i < 4; i++) {
            breaker.tryAcquire();
            breaker.onFailure(0);
        }
        advance(Duration.ofSeconds(31));
        breaker.tryAcquire();
        breaker.onFailure(0);
        assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    @Test
    void ignoredTrialReturnsItsPermit() {
        CircuitBreaker breaker = breaker();
        for (int i = 0; i < 4; i++) {
            breaker.tryAcquire();
            breaker.onFailure(0);
        }
        advance(Duration.ofSeconds(31));
        breaker.tryAcquire();
        breaker.tryAcquire();
        breaker.onIgnored();
        assertThat(breaker.tryAcquire()).isTrue();
    }

    @RepeatedTest(20)
    void concurrentTrialsNeverExceedTheLimit() throws Exception {
        CircuitBreaker breaker = breaker();
        for (int i = 0; i < 4; i++) {
            breaker.tryAcquire();
            breaker.onFailure(0);
        }
        advance(Duration.ofSeconds(31));
        AtomicInteger granted = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(16);
        for (int i = 0; i < 16; i++) {
            Thread.ofVirtual().start(() -> {
                try {
                    start.await();
                    if (breaker.tryAcquire()) {
                        granted.incrementAndGet();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        done.await();
        assertThat(granted).hasValue(2);
    }

    @Test
    void rateLimiterAllowsBurstThenSpacesPermits() {
        RateLimiter limiter = new RateLimiter(RateLimitPolicy.of(2, Duration.ofSeconds(1)), clock);
        assertThat(limiter.reserve(0)).isZero();
        assertThat(limiter.reserve(0)).isZero();
        assertThat(limiter.reserve(Duration.ofMillis(100).toNanos())).isEqualTo(-1);
        long wait = limiter.reserve(Duration.ofSeconds(1).toNanos());
        assertThat(wait).isBetween(Duration.ofMillis(499).toNanos(), Duration.ofMillis(501).toNanos());
        advance(Duration.ofSeconds(2));
        assertThat(limiter.reserve(0)).isZero();
    }

    @Test
    void backoffGrowsAndIsCapped() {
        RetryPolicy policy = RetryPolicy.defaults().jitter(0);
        assertThat(policy.baseDelay(2)).isEqualTo(Duration.ofMillis(200));
        assertThat(policy.baseDelay(3)).isEqualTo(Duration.ofMillis(400));
        assertThat(policy.baseDelay(10)).isEqualTo(Duration.ofSeconds(2));
    }
}

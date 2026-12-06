package io.github.reqhelme.core;

import io.github.reqhelme.core.exception.AdmissionRejectedException;
import io.github.reqhelme.core.exception.ReqHelmeCancelledException;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import io.github.reqhelme.core.exception.TimeoutKind;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConcurrencyLimiterTest {

    private static ExecutionContext context(Duration timeout) {
        return ExecutionContext.start(Deadline.after(timeout), null, ExecutionPhase.ADMISSION);
    }

    @Test
    void permitIsReleasedExactlyOnce() {
        ConcurrencyLimiter limiter = new ConcurrencyLimiter("test", 1, 0);
        ConcurrencyLimiter.Permit permit = limiter.acquire(context(Duration.ofSeconds(1)));
        assertThat(limiter.inUse()).isEqualTo(1);
        permit.close();
        permit.close();
        assertThat(limiter.inUse()).isZero();
    }

    @Test
    void rejectsWhenQueueIsFull() {
        ConcurrencyLimiter limiter = new ConcurrencyLimiter("test", 1, 0);
        limiter.acquire(context(Duration.ofSeconds(1)));
        assertThatThrownBy(() -> limiter.acquire(context(Duration.ofSeconds(1))))
                .isInstanceOf(AdmissionRejectedException.class);
    }

    @Test
    void waitingIsBoundedByTheDeadline() {
        ConcurrencyLimiter limiter = new ConcurrencyLimiter("test", 1, 10);
        limiter.acquire(context(Duration.ofSeconds(5)));
        long start = System.nanoTime();
        assertThatThrownBy(() -> limiter.acquire(context(Duration.ofMillis(200))))
                .isInstanceOfSatisfying(ReqHelmeTimeoutException.class,
                        e -> assertThat(e.getKind()).isEqualTo(TimeoutKind.TOTAL));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
        assertThat(limiter.queued()).isZero();
    }

    @Test
    void cancellationWakesAWaiter() throws Exception {
        ConcurrencyLimiter limiter = new ConcurrencyLimiter("test", 1, 10);
        limiter.acquire(context(Duration.ofSeconds(5)));
        ExecutionContext waiting = context(Duration.ofSeconds(30));
        CompletableFuture<Throwable> result = CompletableFuture.supplyAsync(() -> {
            try {
                limiter.acquire(waiting);
                return null;
            } catch (RuntimeException e) {
                return e;
            }
        }, r -> Thread.ofVirtual().start(r));
        Thread.sleep(100);
        waiting.cancellation().cancel(CancellationReason.CALLER);
        assertThat(result.get(2, TimeUnit.SECONDS)).isInstanceOf(ReqHelmeCancelledException.class);
    }
}

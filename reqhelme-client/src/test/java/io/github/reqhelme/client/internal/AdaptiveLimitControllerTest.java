package io.github.reqhelme.client.internal;

import io.github.reqhelme.client.resilience.AdaptiveConcurrencyPolicy;
import io.github.reqhelme.core.ConcurrencyLimiter;
import io.github.reqhelme.core.Deadline;
import io.github.reqhelme.core.ExecutionContext;
import io.github.reqhelme.core.ExecutionPhase;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class AdaptiveLimitControllerTest {

    private static final long FAST = TimeUnit.MILLISECONDS.toNanos(10);

    private final AdaptiveConcurrencyPolicy policy = AdaptiveConcurrencyPolicy.defaults().withLimits(2, 10, 50);
    private final ConcurrencyLimiter limiter = new ConcurrencyLimiter("adaptive", 10, 100);
    private final AdaptiveLimitController controller = new AdaptiveLimitController(policy, limiter);

    @Test
    void overloadShrinksTheLimitDownToTheMinimum() {
        for (int i = 0; i < 200; i++) {
            controller.update(FAST, true);
        }
        assertThat(limiter.maxConcurrent()).isEqualTo(2);
    }

    @Test
    void growsOnlyWhileTheLimitIsUsed() {
        controller.update(FAST, false);
        for (int i = 0; i < 500; i++) {
            controller.update(FAST, false);
        }
        assertThat(limiter.maxConcurrent()).isEqualTo(10);

        List<ConcurrencyLimiter.Permit> permits = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            permits.add(limiter.acquire(ExecutionContext.start(Deadline.after(Duration.ofSeconds(5)), null,
                    ExecutionPhase.ADMISSION)));
        }
        for (int i = 0; i < 500; i++) {
            controller.update(FAST, false);
        }
        assertThat(limiter.maxConcurrent()).isBetween(11, 50);
        permits.forEach(ConcurrencyLimiter.Permit::close);
    }

    @Test
    void latencyFarAboveTheBestCountsAsOverload() {
        controller.update(FAST, false);
        controller.update(FAST * 10, false);
        assertThat(limiter.maxConcurrent()).isLessThan(10);
    }
}

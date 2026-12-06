package io.github.reqhelme.client.resilience;

import io.github.reqhelme.core.MonotonicClock;

import java.util.Objects;

/** Token bucket for a {@link RateLimitPolicy}. Thread-safe. */
public final class RateLimiter {

    private final RateLimitPolicy policy;
    private final MonotonicClock clock;
    private final double nanosPerPermit;
    private double tokens;
    private long lastRefill;

    public RateLimiter(RateLimitPolicy policy, MonotonicClock clock) {
        this.policy = Objects.requireNonNull(policy, "policy");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.nanosPerPermit = (double) policy.period().toNanos() / policy.permits();
        this.tokens = policy.permits();
        this.lastRefill = clock.nanoTime();
    }

    /**
     * Reserves a permit if the wait for it is at most {@code maxWaitNanos}.
     *
     * @return nanoseconds to wait before sending (0 = now), or {@code -1} if no permit is available in time
     */
    public synchronized long reserve(long maxWaitNanos) {
        long now = clock.nanoTime();
        tokens = Math.min(policy.permits(), tokens + (now - lastRefill) / nanosPerPermit);
        lastRefill = now;
        if (tokens >= 1.0) {
            tokens -= 1.0;
            return 0L;
        }
        long wait = (long) Math.ceil((1.0 - tokens) * nanosPerPermit);
        if (wait > maxWaitNanos) {
            return -1L;
        }
        tokens -= 1.0;
        return wait;
    }

    /** Returns a reserved permit that was not used (e.g. the caller was cancelled while waiting). */
    public synchronized void release() {
        tokens = Math.min(policy.permits(), tokens + 1.0);
    }

    public RateLimitPolicy policy() {
        return policy;
    }
}

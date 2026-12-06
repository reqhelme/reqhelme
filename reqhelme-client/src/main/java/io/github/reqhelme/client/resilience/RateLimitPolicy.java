package io.github.reqhelme.client.resilience;

import java.time.Duration;
import java.util.Objects;

/**
 * Client-side rate limit: at most {@code permits} attempts per {@code period}, as a token bucket
 * that allows short bursts up to {@code permits}. A request waits for a permit only if it fits in
 * its remaining deadline; otherwise it is rejected with {@link RateLimitedException} without being
 * sent. Off by default. The quota must come from the downstream contract, so there is no default
 * value.
 */
public record RateLimitPolicy(int permits, Duration period) {

    public RateLimitPolicy {
        if (permits < 1) {
            throw new IllegalArgumentException("permits must be >= 1");
        }
        Objects.requireNonNull(period, "period");
        if (period.isNegative() || period.isZero()) {
            throw new IllegalArgumentException("period must be positive");
        }
    }

    public static RateLimitPolicy of(int permits, Duration period) {
        return new RateLimitPolicy(permits, period);
    }
}

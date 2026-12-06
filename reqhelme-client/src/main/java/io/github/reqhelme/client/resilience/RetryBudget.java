package io.github.reqhelme.client.resilience;

import io.github.reqhelme.core.MonotonicClock;

import java.util.Objects;

/**
 * Limits retries to a fraction of traffic. Every logical request deposits {@code ratio} tokens, every
 * retry withdraws one, and {@code minPerSecond} tokens accrue over time so low-traffic clients can
 * still retry. Balance is capped, so a quiet period cannot save up an unbounded burst. Thread-safe.
 */
public final class RetryBudget {

    private final double ratio;
    private final int minPerSecond;
    private final MonotonicClock clock;
    private final double maxTokens;
    private double tokens;
    private long lastRefill;

    public RetryBudget(double ratio, int minPerSecond, MonotonicClock clock) {
        this.ratio = ratio;
        this.minPerSecond = minPerSecond;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.maxTokens = Math.max(10.0, minPerSecond * 10.0);
        this.tokens = minPerSecond;
        this.lastRefill = clock.nanoTime();
    }

    /** Whether this budget limits anything. */
    public boolean enabled() {
        return ratio > 0.0 || minPerSecond > 0;
    }

    public synchronized void onRequest() {
        refill();
        tokens = Math.min(maxTokens, tokens + ratio);
    }

    /** Withdraws one retry if the budget allows it. */
    public synchronized boolean tryRetry() {
        refill();
        if (tokens >= 1.0) {
            tokens -= 1.0;
            return true;
        }
        return false;
    }

    private void refill() {
        long now = clock.nanoTime();
        double seconds = (now - lastRefill) / 1_000_000_000.0;
        lastRefill = now;
        tokens = Math.min(maxTokens, tokens + seconds * minPerSecond);
    }
}

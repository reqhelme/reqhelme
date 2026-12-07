package io.github.reqhelme.client.internal;

import io.github.reqhelme.client.observe.RequestObserver;
import io.github.reqhelme.client.observe.RequestSummary;
import io.github.reqhelme.client.resilience.AdaptiveConcurrencyPolicy;
import io.github.reqhelme.core.ConcurrencyLimiter;

/** Adjusts a limiter from completed requests (AIMD with a latency gradient). */
final class AdaptiveLimitController implements RequestObserver {

    private static final int HTTP_TOO_MANY_REQUESTS = 429;
    private static final int HTTP_SERVICE_UNAVAILABLE = 503;
    /** Forget the best latency now and then so the baseline can follow a slower but healthy service. */
    private static final int REPROBE_SAMPLES = 1_000;

    private final AdaptiveConcurrencyPolicy policy;
    private final ConcurrencyLimiter limiter;
    private double limit;
    private long minRttNanos = Long.MAX_VALUE;
    private long lastDecreaseNanos;
    private long samples;

    AdaptiveLimitController(AdaptiveConcurrencyPolicy policy, ConcurrencyLimiter limiter) {
        this.policy = policy;
        this.limiter = limiter;
        this.limit = policy.initialLimit();
    }

    @Override
    public void onComplete(RequestSummary summary) {
        if (summary.source() != RequestSummary.Source.NETWORK || summary.attempts() == 0) {
            return;
        }
        RequestSummary.Outcome outcome = summary.outcome();
        if (outcome == RequestSummary.Outcome.REJECTED || outcome == RequestSummary.Outcome.CANCELLED) {
            return;
        }
        boolean overloadSignal = outcome == RequestSummary.Outcome.TIMEOUT
                || summary.status() == HTTP_TOO_MANY_REQUESTS || summary.status() == HTTP_SERVICE_UNAVAILABLE;
        update(summary.elapsed().toNanos() / Math.max(1, summary.attempts()), overloadSignal);
    }

    synchronized void update(long rttNanos, boolean overloadSignal) {
        long now = System.nanoTime();
        if (++samples % REPROBE_SAMPLES == 0) {
            minRttNanos = rttNanos;
        } else if (!overloadSignal) {
            minRttNanos = Math.min(minRttNanos, rttNanos);
        }
        boolean slow = minRttNanos != Long.MAX_VALUE && rttNanos > minRttNanos * policy.tolerance();
        if (overloadSignal || slow) {
            long cooldown = minRttNanos == Long.MAX_VALUE ? 0L : minRttNanos;
            if (now - lastDecreaseNanos >= cooldown) {
                limit = Math.max(policy.minLimit(), limit * policy.backoffRatio());
                lastDecreaseNanos = now;
            }
        } else if (limiter.inUse() * 2 >= (int) limit) {
            limit = Math.min(policy.maxLimit(), limit + 1.0 / limit);
        }
        int target = (int) limit;
        if (target != limiter.maxConcurrent()) {
            limiter.setLimit(target);
        }
    }
}

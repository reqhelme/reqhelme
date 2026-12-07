package io.github.reqhelme.client.internal;

import io.github.reqhelme.client.resilience.RateLimiter;
import io.github.reqhelme.client.resilience.RetryPolicy;
import io.github.reqhelme.client.resilience.RuntimePolicies;
import io.github.reqhelme.core.ConcurrencyLimiter;
import io.github.reqhelme.core.MonotonicClock;

import java.time.Duration;

/**
 * One client's view of a {@link RuntimePolicies}: the effective timeout, retry, breaker and rate
 * limiter, rebuilt when a new snapshot is published.
 */
final class RuntimePolicyState {

    record Effective(long version, Duration timeout, RetryPolicy retry, BreakerRegistry breakers,
                     RateLimiter rateLimiter) {
    }

    private final RuntimePolicies policies;
    private final String clientName;
    private final MonotonicClock clock;
    private final Duration baseTimeout;
    private final RetryPolicy baseRetry;
    private final BreakerRegistry baseBreakers;
    private final RateLimiter baseRateLimiter;
    private final ConcurrencyLimiter limiter;
    private final int baseLimit;
    private final RuntimePolicies.Listener refresher = (before, after) -> current();
    private volatile Effective effective;

    RuntimePolicyState(RuntimePolicies policies, String clientName, MonotonicClock clock, Duration baseTimeout,
                       RetryPolicy baseRetry, BreakerRegistry baseBreakers, RateLimiter baseRateLimiter,
                       ConcurrencyLimiter limiter) {
        this.policies = policies;
        this.clientName = clientName;
        this.clock = clock;
        this.baseTimeout = baseTimeout;
        this.baseRetry = baseRetry;
        this.baseBreakers = baseBreakers;
        this.baseRateLimiter = baseRateLimiter;
        this.limiter = limiter;
        this.baseLimit = limiter.maxConcurrent();
        policies.addListener(refresher);
        current();
    }

    /** Stops following the policies; called when the client closes. */
    void close() {
        policies.removeListener(refresher);
    }

    Effective current() {
        RuntimePolicies.Snapshot snapshot = policies.current();
        Effective known = effective;
        if (known != null && known.version() == snapshot.version()) {
            return known;
        }
        synchronized (this) {
            snapshot = policies.current();
            known = effective;
            if (known != null && known.version() == snapshot.version()) {
                return known;
            }
            Effective next = derive(snapshot, known);
            int limit = snapshot.maxConcurrentRequests() != null ? snapshot.maxConcurrentRequests() : baseLimit;
            if (limiter.maxConcurrent() != limit) {
                limiter.setLimit(limit);
            }
            effective = next;
            return next;
        }
    }

    private Effective derive(RuntimePolicies.Snapshot snapshot, Effective previous) {
        BreakerRegistry breakers;
        if (snapshot.circuitBreakerOff()) {
            breakers = null;
        } else if (snapshot.circuitBreaker() == null) {
            breakers = baseBreakers;
        } else if (previous != null && previous.breakers() != null && previous.breakers() != baseBreakers
                && previous.breakers().policy().equals(snapshot.circuitBreaker())) {
            breakers = previous.breakers();
        } else {
            breakers = new BreakerRegistry(clientName, snapshot.circuitBreaker(), clock);
        }
        RateLimiter rateLimiter;
        if (snapshot.rateLimitOff()) {
            rateLimiter = null;
        } else if (snapshot.rateLimit() == null) {
            rateLimiter = baseRateLimiter;
        } else if (previous != null && previous.rateLimiter() != null && previous.rateLimiter() != baseRateLimiter
                && previous.rateLimiter().policy().equals(snapshot.rateLimit())) {
            rateLimiter = previous.rateLimiter();
        } else {
            rateLimiter = new RateLimiter(snapshot.rateLimit(), clock);
        }
        return new Effective(snapshot.version(),
                snapshot.timeout() != null ? snapshot.timeout() : baseTimeout,
                snapshot.retry() != null ? snapshot.retry() : baseRetry,
                breakers, rateLimiter);
    }
}

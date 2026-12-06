package io.github.reqhelme.client.resilience;

import java.time.Duration;
import java.util.Objects;
import java.util.Set;

/**
 * Retry settings. Retries are off by default; {@link #defaults()} gives a conservative policy:
 * 3 attempts in total, 200 ms initial backoff doubling up to 2 s with jitter, retrying 429, 502,
 * 503 and 504 responses and transport failures, within a retry budget of 20 % of requests plus
 * 10 retries per second.
 *
 * <p>Safety rules that settings cannot override:
 * <ul>
 *   <li>a request that provably was not sent (connect refused, DNS, admission) may always be retried;</li>
 *   <li>a request that may have reached the server is retried only if it is replay-safe: an
 *       idempotent method (GET, HEAD, OPTIONS, PUT, DELETE), an {@code Idempotency-Key} header, or
 *       {@code .idempotent()} on the request;</li>
 *   <li>non-repeatable bodies (streams) are never resent;</li>
 *   <li>the total deadline, caller cancellation and open circuit breakers are never retried;</li>
 *   <li>a backoff (including {@code Retry-After}) that would not fit in the remaining deadline ends
 *       the retries;</li>
 *   <li>when the client's retry budget is used up, failures are returned instead of retried, so
 *       retries cannot multiply load during an outage.</li>
 * </ul>
 *
 * @param maxAttempts        total attempts including the first; 1 disables retries
 * @param initialBackoff     delay before the second attempt
 * @param multiplier         backoff growth per attempt
 * @param maxBackoff         upper bound for one delay
 * @param jitter             fraction of the delay randomized (0 = none, 0.5 = up to ±50 %)
 * @param retryStatuses      response statuses that trigger a retry
 * @param honorRetryAfter    use the server's {@code Retry-After} when present (capped by {@code maxRetryAfter})
 * @param maxRetryAfter      largest accepted {@code Retry-After}; larger values end the retries
 * @param attemptTimeout     limit for one attempt to receive response headers, or {@code null};
 *                           always capped by the total deadline
 * @param budgetRatio        retries allowed per logical request on average (0.2 = 20 %); 0 disables the budget
 * @param budgetMinPerSecond retries always allowed per second regardless of traffic
 */
public record RetryPolicy(int maxAttempts, Duration initialBackoff, double multiplier, Duration maxBackoff,
                          double jitter, Set<Integer> retryStatuses, boolean honorRetryAfter,
                          Duration maxRetryAfter, Duration attemptTimeout, double budgetRatio,
                          int budgetMinPerSecond) {

    /** No retries. */
    public static final RetryPolicy NONE = new RetryPolicy(1, Duration.ZERO, 1.0, Duration.ZERO, 0.0, Set.of(),
            false, Duration.ZERO, null, 0.0, 0);

    public RetryPolicy {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be >= 1");
        }
        Objects.requireNonNull(initialBackoff, "initialBackoff");
        Objects.requireNonNull(maxBackoff, "maxBackoff");
        Objects.requireNonNull(maxRetryAfter, "maxRetryAfter");
        if (initialBackoff.isNegative() || maxBackoff.isNegative() || maxRetryAfter.isNegative()) {
            throw new IllegalArgumentException("Durations must not be negative");
        }
        if (attemptTimeout != null && (attemptTimeout.isNegative() || attemptTimeout.isZero())) {
            throw new IllegalArgumentException("attemptTimeout must be positive");
        }
        if (multiplier < 1.0) {
            throw new IllegalArgumentException("multiplier must be >= 1");
        }
        if (jitter < 0.0 || jitter > 1.0) {
            throw new IllegalArgumentException("jitter must be between 0 and 1");
        }
        if (budgetRatio < 0.0 || budgetMinPerSecond < 0) {
            throw new IllegalArgumentException("Retry budget values must not be negative");
        }
        retryStatuses = Set.copyOf(retryStatuses);
    }

    public static RetryPolicy defaults() {
        return new RetryPolicy(3, Duration.ofMillis(200), 2.0, Duration.ofSeconds(2), 0.5,
                Set.of(429, 502, 503, 504), true, Duration.ofSeconds(30), null, 0.2, 10);
    }

    public boolean enabled() {
        return maxAttempts > 1;
    }

    public RetryPolicy maxAttempts(int value) {
        return new RetryPolicy(value, initialBackoff, multiplier, maxBackoff, jitter, retryStatuses, honorRetryAfter,
                maxRetryAfter, attemptTimeout, budgetRatio, budgetMinPerSecond);
    }

    public RetryPolicy backoff(Duration initial, double growth, Duration max) {
        return new RetryPolicy(maxAttempts, initial, growth, max, jitter, retryStatuses, honorRetryAfter,
                maxRetryAfter, attemptTimeout, budgetRatio, budgetMinPerSecond);
    }

    public RetryPolicy jitter(double value) {
        return new RetryPolicy(maxAttempts, initialBackoff, multiplier, maxBackoff, value, retryStatuses,
                honorRetryAfter, maxRetryAfter, attemptTimeout, budgetRatio, budgetMinPerSecond);
    }

    public RetryPolicy retryStatuses(Integer... statuses) {
        return new RetryPolicy(maxAttempts, initialBackoff, multiplier, maxBackoff, jitter, Set.of(statuses),
                honorRetryAfter, maxRetryAfter, attemptTimeout, budgetRatio, budgetMinPerSecond);
    }

    public RetryPolicy honorRetryAfter(boolean value, Duration max) {
        return new RetryPolicy(maxAttempts, initialBackoff, multiplier, maxBackoff, jitter, retryStatuses, value, max,
                attemptTimeout, budgetRatio, budgetMinPerSecond);
    }

    public RetryPolicy attemptTimeout(Duration value) {
        return new RetryPolicy(maxAttempts, initialBackoff, multiplier, maxBackoff, jitter, retryStatuses,
                honorRetryAfter, maxRetryAfter, value, budgetRatio, budgetMinPerSecond);
    }

    public RetryPolicy budget(double ratio, int minPerSecond) {
        return new RetryPolicy(maxAttempts, initialBackoff, multiplier, maxBackoff, jitter, retryStatuses,
                honorRetryAfter, maxRetryAfter, attemptTimeout, ratio, minPerSecond);
    }

    /** Retries limited only by {@code maxAttempts} and the deadline. */
    public RetryPolicy withoutBudget() {
        return budget(0.0, 0);
    }

    /** Backoff before attempt {@code nextAttempt} (2 = first retry), without jitter. */
    public Duration baseDelay(int nextAttempt) {
        double factor = Math.pow(multiplier, Math.max(0, nextAttempt - 2));
        double nanos = initialBackoff.toNanos() * factor;
        long capped = (long) Math.min(nanos, (double) maxBackoff.toNanos());
        return Duration.ofNanos(Math.max(0L, capped));
    }
}

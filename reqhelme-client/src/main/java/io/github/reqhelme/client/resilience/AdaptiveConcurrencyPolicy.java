package io.github.reqhelme.client.resilience;

/**
 * Lets the client's concurrency limit follow the downstream service instead of a fixed number.
 *
 * <p>Off by default. The limit starts at {@code initialLimit} and moves between {@code minLimit}
 * and {@code maxLimit}: it grows by about one per round of successful requests while the client is
 * using at least half of it, and shrinks by {@code backoffRatio} when a request times out, gets 429
 * or 503, or takes longer than {@code tolerance} times the lowest recent latency. Decreases happen
 * at most once per lowest-latency interval, which keeps one slow burst from collapsing the limit.
 * Requests over the limit queue as usual ({@code maxQueuedRequests}).
 *
 * @param minLimit     lower bound (at least 1)
 * @param maxLimit     upper bound
 * @param initialLimit starting value
 * @param tolerance    latency growth, relative to the best observed, treated as overload (above 1.0)
 * @param backoffRatio multiplier applied on overload (between 0.5 and 1.0)
 */
public record AdaptiveConcurrencyPolicy(int minLimit, int maxLimit, int initialLimit, double tolerance,
                                        double backoffRatio) {

    public AdaptiveConcurrencyPolicy {
        if (minLimit < 1 || maxLimit < minLimit || initialLimit < minLimit || initialLimit > maxLimit) {
            throw new IllegalArgumentException("need 1 <= minLimit <= initialLimit <= maxLimit");
        }
        if (!(tolerance > 1.0)) {
            throw new IllegalArgumentException("tolerance must be > 1.0");
        }
        if (!(backoffRatio >= 0.5 && backoffRatio < 1.0)) {
            throw new IllegalArgumentException("backoffRatio must be in [0.5, 1.0)");
        }
    }

    /** Between 1 and 200, starting at 20, overload at 2x best latency, back off by 10 %. */
    public static AdaptiveConcurrencyPolicy defaults() {
        return new AdaptiveConcurrencyPolicy(1, 200, 20, 2.0, 0.9);
    }

    public AdaptiveConcurrencyPolicy withLimits(int minLimit, int initialLimit, int maxLimit) {
        return new AdaptiveConcurrencyPolicy(minLimit, maxLimit, initialLimit, tolerance, backoffRatio);
    }
}

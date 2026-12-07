package io.github.reqhelme.client.resilience;

import java.time.Duration;
import java.util.Objects;

/**
 * Hedged requests: if no response has arrived after {@code delay}, send the same request again and
 * use whichever answers first; the slower copy is cancelled.
 *
 * <p>Off by default. Only replay-safe requests are hedged: idempotent methods, requests marked
 * {@code idempotent()} or carrying an idempotency key, and only with a repeatable body. A copy wins
 * with any response except 429 and 5xx; if a copy gets one of those while another is still running,
 * the other is awaited. Hedges draw from a budget: each request earns {@code budgetRatio} of a
 * token (default 0.1, so at most about 10 % extra requests), capped at {@code maxTokens}; with no
 * token left the request simply waits for its first copy, which keeps an outage from doubling load.
 *
 * @param delay       how long to wait before sending another copy
 * @param maxHedges   extra copies per request (default 1)
 * @param budgetRatio tokens earned per request
 * @param maxTokens   token cap, which bounds bursts of hedges
 */
public record HedgePolicy(Duration delay, int maxHedges, double budgetRatio, double maxTokens) {

    public HedgePolicy {
        Objects.requireNonNull(delay, "delay");
        if (delay.isNegative() || delay.isZero()) {
            throw new IllegalArgumentException("delay must be positive");
        }
        if (maxHedges < 1) {
            throw new IllegalArgumentException("maxHedges must be >= 1");
        }
        if (!(budgetRatio > 0.0 && budgetRatio <= 1.0)) {
            throw new IllegalArgumentException("budgetRatio must be in (0, 1]");
        }
        if (!(maxTokens >= 1.0)) {
            throw new IllegalArgumentException("maxTokens must be >= 1");
        }
    }

    /** One hedge after {@code delay}, budget 10 % of requests, bursts up to 10. */
    public static HedgePolicy after(Duration delay) {
        return new HedgePolicy(delay, 1, 0.1, 10.0);
    }

    public HedgePolicy withMaxHedges(int maxHedges) {
        return new HedgePolicy(delay, maxHedges, budgetRatio, maxTokens);
    }

    public HedgePolicy withBudget(double budgetRatio, double maxTokens) {
        return new HedgePolicy(delay, maxHedges, budgetRatio, maxTokens);
    }
}

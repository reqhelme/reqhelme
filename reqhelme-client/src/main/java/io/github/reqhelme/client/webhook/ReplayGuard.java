package io.github.reqhelme.client.webhook;

import java.time.Instant;

/**
 * Remembers webhook ids so a delivery cannot be processed twice. Use a shared implementation
 * (Redis {@code SET NX} with expiry, a database unique key) when several instances receive webhooks.
 */
@FunctionalInterface
public interface ReplayGuard {

    /**
     * Records {@code id} until {@code keepUntil}.
     *
     * @return {@code true} the first time an id is seen, {@code false} for a repeat
     */
    boolean firstSeen(String id, Instant keepUntil);
}

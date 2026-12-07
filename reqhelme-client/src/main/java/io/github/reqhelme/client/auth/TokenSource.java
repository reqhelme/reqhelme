package io.github.reqhelme.client.auth;

import io.github.reqhelme.core.Deadline;

import java.io.IOException;

/**
 * Obtains tokens, usually from a token endpoint. Wrapped by {@link Auth#tokens}, which adds caching,
 * single-flight acquisition, refresh before expiry and 401 handling, so implementations only fetch.
 *
 * <p>Called by one thread at a time per cache. Must respect the given deadline and must not log
 * or include secrets in exceptions.
 */
public interface TokenSource {

    AccessToken fetch(Deadline deadline) throws IOException;

    /**
     * Renews a token that carries a refresh token. The default obtains a new one with
     * {@link #fetch}; client-credentials flows usually do exactly that.
     */
    default AccessToken refresh(AccessToken current, Deadline deadline) throws IOException {
        return fetch(deadline);
    }

    /** Called once when the server rejected {@code token}; sources that cache or share tokens drop it. */
    default void invalidate(AccessToken token) {
    }
}

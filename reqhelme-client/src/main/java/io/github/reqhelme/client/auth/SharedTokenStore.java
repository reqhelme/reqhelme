package io.github.reqhelme.client.auth;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Storage shared by several application instances (Redis, Hazelcast, a database, a Spring
 * {@code Cache}) so that they reuse one access token instead of each fetching their own.
 * Implementations must be thread-safe and should fail softly: an exception from the store is
 * treated as a miss and the token is fetched from the token endpoint as usual.
 *
 * <p>Only the access token and its expiry are stored, never refresh tokens or client secrets.
 * Tokens are bearer credentials: protect the store accordingly (network isolation,
 * authentication, encryption at rest where available).
 */
public interface SharedTokenStore {

    Optional<SharedToken> get(String key);

    void put(String key, SharedToken token);

    /**
     * Removes the entry for {@code key} if it still holds {@code tokenValue}, so a token another
     * instance has stored meanwhile survives. Called after a token was rejected with 401.
     */
    void remove(String key, String tokenValue);

    /**
     * A stored access token.
     *
     * @param value     the token; never printed
     * @param expiresAt wall-clock expiry, or {@code null} if the issuer gave none
     */
    record SharedToken(String value, Instant expiresAt) implements Serializable {

        public SharedToken {
            Objects.requireNonNull(value, "value");
        }

        @Override
        public String toString() {
            return "SharedToken[expiresAt=" + expiresAt + "]";
        }
    }
}

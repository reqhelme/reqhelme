package io.github.reqhelme.client.auth;

import io.github.reqhelme.client.http.HttpHeaders;

import java.time.Duration;
import java.util.Objects;

/**
 * Token cache behavior. Defaults: {@code Authorization: Bearer <token>}, refresh 30 s before expiry
 * (at most half the lifetime, with jitter), 5 s clock skew allowance, 10 s limit for one token
 * request, and 1 s pause after a failed acquisition so callers don't stampede a failing endpoint.
 *
 * @param headerName     header carrying the token
 * @param prefix         text before the token, e.g. {@code "Bearer "}; may be empty
 * @param refreshBefore  start refreshing this long before expiry (capped at half the lifetime)
 * @param clockSkew      treat tokens as expired this much earlier (capped at a tenth of the lifetime)
 * @param fetchTimeout   limit for one token acquisition, shared by all waiting requests
 * @param failureBackoff after a failed acquisition, fail fast for this long instead of retrying
 */
public record TokenCacheOptions(String headerName, String prefix, Duration refreshBefore, Duration clockSkew,
                                Duration fetchTimeout, Duration failureBackoff) {

    public TokenCacheOptions {
        if (!HttpHeaders.isToken(headerName)) {
            throw new IllegalArgumentException("Invalid header name: " + headerName);
        }
        Objects.requireNonNull(prefix, "prefix");
        Objects.requireNonNull(refreshBefore, "refreshBefore");
        Objects.requireNonNull(clockSkew, "clockSkew");
        Objects.requireNonNull(fetchTimeout, "fetchTimeout");
        Objects.requireNonNull(failureBackoff, "failureBackoff");
        if (fetchTimeout.isNegative() || fetchTimeout.isZero()) {
            throw new IllegalArgumentException("fetchTimeout must be positive");
        }
    }

    public static TokenCacheOptions defaults() {
        return new TokenCacheOptions(HttpHeaders.AUTHORIZATION, Auth.BEARER_PREFIX, Duration.ofSeconds(30),
                Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(1));
    }

    public TokenCacheOptions header(String name, String tokenPrefix) {
        return new TokenCacheOptions(name, tokenPrefix, refreshBefore, clockSkew, fetchTimeout, failureBackoff);
    }

    public TokenCacheOptions refreshBefore(Duration value) {
        return new TokenCacheOptions(headerName, prefix, value, clockSkew, fetchTimeout, failureBackoff);
    }

    public TokenCacheOptions clockSkew(Duration value) {
        return new TokenCacheOptions(headerName, prefix, refreshBefore, value, fetchTimeout, failureBackoff);
    }

    public TokenCacheOptions fetchTimeout(Duration value) {
        return new TokenCacheOptions(headerName, prefix, refreshBefore, clockSkew, value, failureBackoff);
    }

    public TokenCacheOptions failureBackoff(Duration value) {
        return new TokenCacheOptions(headerName, prefix, refreshBefore, clockSkew, fetchTimeout, value);
    }
}

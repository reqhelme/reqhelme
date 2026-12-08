package io.github.reqhelme.client.auth;

import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpStatus;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Token cache behavior. Defaults: {@code Authorization: Bearer <token>}, refresh 30 s before expiry
 * (at most half the lifetime, with jitter), 5 s clock skew allowance, 10 s limit for one token
 * request, 1 s pause after a failed acquisition so callers don't stampede a failing endpoint, and
 * on {@code 401} a new token and one replay of the request.
 *
 * @param headerName     header carrying the token
 * @param prefix         text before the token, e.g. {@code "Bearer "}; may be empty
 * @param refreshBefore  start refreshing this long before expiry (capped at half the lifetime)
 * @param clockSkew      treat tokens as expired this much earlier (capped at a tenth of the lifetime)
 * @param fetchTimeout      limit for one token acquisition, shared by all waiting requests
 * @param failureBackoff    after a failed acquisition, fail fast for this long instead of retrying
 * @param onRejectedToken   what to do when the server rejects a cached token (default
 *                          {@link RejectedTokenPolicy#REFRESH_AND_RETRY})
 * @param rejectionStatuses response statuses that mean "token rejected" (default {@code 401})
 */
public record TokenCacheOptions(String headerName, String prefix, Duration refreshBefore, Duration clockSkew,
                                Duration fetchTimeout, Duration failureBackoff,
                                RejectedTokenPolicy onRejectedToken, Set<Integer> rejectionStatuses) {

    private static final Set<Integer> DEFAULT_REJECTION_STATUSES = Set.of(HttpStatus.UNAUTHORIZED.value());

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
        Objects.requireNonNull(onRejectedToken, "onRejectedToken");
        rejectionStatuses = Set.copyOf(Objects.requireNonNull(rejectionStatuses, "rejectionStatuses"));
        if (rejectionStatuses.isEmpty()) {
            throw new IllegalArgumentException("rejectionStatuses must not be empty");
        }
        for (int status : rejectionStatuses) {
            if (status < 400 || status > 499) {
                throw new IllegalArgumentException("rejectionStatuses must be 4xx statuses: " + status);
            }
        }
    }

    /** Options with the default rejection handling ({@code 401}, refresh and retry once). */
    public TokenCacheOptions(String headerName, String prefix, Duration refreshBefore, Duration clockSkew,
                             Duration fetchTimeout, Duration failureBackoff) {
        this(headerName, prefix, refreshBefore, clockSkew, fetchTimeout, failureBackoff,
                RejectedTokenPolicy.REFRESH_AND_RETRY, DEFAULT_REJECTION_STATUSES);
    }

    public static TokenCacheOptions defaults() {
        return new TokenCacheOptions(HttpHeaders.AUTHORIZATION, Auth.BEARER_PREFIX, Duration.ofSeconds(30),
                Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(1));
    }

    public TokenCacheOptions header(String name, String tokenPrefix) {
        return new TokenCacheOptions(name, tokenPrefix, refreshBefore, clockSkew, fetchTimeout, failureBackoff,
                onRejectedToken, rejectionStatuses);
    }

    public TokenCacheOptions refreshBefore(Duration value) {
        return new TokenCacheOptions(headerName, prefix, value, clockSkew, fetchTimeout, failureBackoff,
                onRejectedToken, rejectionStatuses);
    }

    public TokenCacheOptions clockSkew(Duration value) {
        return new TokenCacheOptions(headerName, prefix, refreshBefore, value, fetchTimeout, failureBackoff,
                onRejectedToken, rejectionStatuses);
    }

    public TokenCacheOptions fetchTimeout(Duration value) {
        return new TokenCacheOptions(headerName, prefix, refreshBefore, clockSkew, value, failureBackoff,
                onRejectedToken, rejectionStatuses);
    }

    public TokenCacheOptions failureBackoff(Duration value) {
        return new TokenCacheOptions(headerName, prefix, refreshBefore, clockSkew, fetchTimeout, value,
                onRejectedToken, rejectionStatuses);
    }

    /** What to do when the server rejects a cached token. */
    public TokenCacheOptions onRejectedToken(RejectedTokenPolicy policy) {
        return new TokenCacheOptions(headerName, prefix, refreshBefore, clockSkew, fetchTimeout, failureBackoff,
                policy, rejectionStatuses);
    }

    /**
     * Response statuses that mean the token was rejected, e.g. {@code rejectionStatuses(401, 403)}
     * for APIs that answer an expired token with {@code 403}.
     */
    public TokenCacheOptions rejectionStatuses(int... statuses) {
        Set<Integer> values = new LinkedHashSet<>();
        for (int status : statuses) {
            values.add(status);
        }
        return new TokenCacheOptions(headerName, prefix, refreshBefore, clockSkew, fetchTimeout, failureBackoff,
                onRejectedToken, values);
    }
}

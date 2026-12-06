package io.github.reqhelme.client.cache;

import io.github.reqhelme.client.http.HttpHeaders;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * A stored GET response. {@code storedAt} is when the downstream response was received; serving
 * the entry (as a hit or as a fallback) never changes it, so an entry can only age.
 *
 * @param status        HTTP status (only 200 responses are stored)
 * @param headers       read-only response headers
 * @param body          body bytes; treated as immutable and never handed out directly
 * @param storedAt      wall-clock time the response was received
 * @param freshFor      how long the entry counts as fresh for cache-first reads
 * @param varyValues    request header values the response varies on (lower-case names)
 */
public record CachedResponse(int status, HttpHeaders headers, byte[] body, Instant storedAt, Duration freshFor,
                             Map<String, String> varyValues) {

    public CachedResponse {
        Objects.requireNonNull(headers, "headers");
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(storedAt, "storedAt");
        Objects.requireNonNull(freshFor, "freshFor");
        headers = headers.readOnly();
        varyValues = Map.copyOf(varyValues);
    }

    public Duration age(Instant now) {
        Duration age = Duration.between(storedAt, now);
        return age.isNegative() ? Duration.ZERO : age;
    }

    public boolean isFresh(Instant now) {
        return age(now).compareTo(freshFor) < 0;
    }

    /** Approximate retained size, used for byte limits. */
    public long sizeBytes() {
        return body.length + 64L * headers.size() + 128L;
    }

    @Override
    public String toString() {
        return "CachedResponse[" + status + ", " + body.length + " bytes, storedAt=" + storedAt + "]";
    }
}

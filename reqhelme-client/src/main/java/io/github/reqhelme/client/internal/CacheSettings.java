package io.github.reqhelme.client.internal;

import io.github.reqhelme.client.cache.CacheFallbackTrigger;

import java.time.Duration;
import java.util.Set;

/**
 * Per-request caching choices.
 *
 * @param ttl            cache-first freshness, or {@code null}
 * @param fallbackMaxAge oldest response usable as a fallback, or {@code null}
 * @param triggers       failures that allow a fallback
 * @param partition      caller-supplied identity partition (tenant, principal), or {@code null}
 * @param deduplicate    share one in-flight execution among identical concurrent requests
 */
record CacheSettings(Duration ttl, Duration fallbackMaxAge, Set<CacheFallbackTrigger> triggers, String partition,
                     boolean deduplicate) {

    static final CacheSettings NONE = new CacheSettings(null, null, Set.of(), null, false);

    boolean active() {
        return ttl != null || fallbackMaxAge != null || deduplicate;
    }

    boolean stores() {
        return ttl != null || fallbackMaxAge != null;
    }

    CacheSettings withTtl(Duration value) {
        return new CacheSettings(value, fallbackMaxAge, triggers, partition, deduplicate);
    }

    CacheSettings withFallback(Duration maxAge, Set<CacheFallbackTrigger> on) {
        return new CacheSettings(ttl, maxAge, Set.copyOf(on), partition, deduplicate);
    }

    CacheSettings withPartition(String value) {
        return new CacheSettings(ttl, fallbackMaxAge, triggers, value, deduplicate);
    }

    CacheSettings withDeduplication() {
        return new CacheSettings(ttl, fallbackMaxAge, triggers, partition, true);
    }
}

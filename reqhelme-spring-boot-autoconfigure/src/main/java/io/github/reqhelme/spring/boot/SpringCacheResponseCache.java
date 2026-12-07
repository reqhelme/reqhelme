package io.github.reqhelme.spring.boot;

import io.github.reqhelme.client.cache.CachedResponse;
import io.github.reqhelme.client.cache.CachedResponseCodec;
import io.github.reqhelme.client.cache.ResponseCache;
import org.springframework.cache.Cache;

import java.util.Objects;

/**
 * Stores ReqHelme GET responses in a Spring {@link Cache}, so any Spring cache backend (Caffeine,
 * Redis, Hazelcast, JCache, ...) can hold them. Entries are written as bytes with
 * {@link CachedResponseCodec}, which works with every value serializer; unreadable entries are
 * evicted and treated as misses.
 *
 * <p>Mark the cache {@code shared} when other application instances read it (Redis, Hazelcast):
 * responses marked {@code Cache-Control: private} are then not stored. ReqHelme's own bounds
 * (1 MiB per entry) still apply; size and expiry of the backend are configured on the backend.
 */
public final class SpringCacheResponseCache implements ResponseCache {

    private final Cache cache;
    private final boolean shared;

    public SpringCacheResponseCache(Cache cache, boolean shared) {
        this.cache = Objects.requireNonNull(cache, "cache");
        this.shared = shared;
    }

    @Override
    public CachedResponse get(String key) {
        Cache.ValueWrapper wrapper = cache.get(key);
        if (wrapper == null || !(wrapper.get() instanceof byte[] bytes)) {
            return null;
        }
        try {
            return CachedResponseCodec.decode(bytes);
        } catch (IllegalArgumentException unreadable) {
            cache.evict(key);
            return null;
        }
    }

    @Override
    public void put(String key, CachedResponse response) {
        cache.put(key, CachedResponseCodec.encode(response));
    }

    @Override
    public void invalidate(String key) {
        cache.evict(key);
    }

    @Override
    public void invalidateAll() {
        cache.clear();
    }

    @Override
    public boolean isShared() {
        return shared;
    }

    @Override
    public String toString() {
        return "SpringCacheResponseCache[" + cache.getName() + (shared ? ", shared" : "") + "]";
    }
}

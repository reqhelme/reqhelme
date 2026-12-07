package io.github.reqhelme.spring.boot;

import io.github.reqhelme.client.auth.SharedTokenStore;
import org.springframework.cache.Cache;

import java.util.Objects;
import java.util.Optional;

/**
 * {@link SharedTokenStore} on a Spring {@link Cache}, e.g. a Redis cache, so that application
 * instances share access tokens. Expiry is checked on read; configure a cache time-to-live longer
 * than your token lifetimes so entries do not linger forever.
 */
public final class SpringCacheTokenStore implements SharedTokenStore {

    private final Cache cache;

    public SpringCacheTokenStore(Cache cache) {
        this.cache = Objects.requireNonNull(cache, "cache");
    }

    @Override
    public Optional<SharedToken> get(String key) {
        return Optional.ofNullable(cache.get(key, SharedToken.class));
    }

    @Override
    public void put(String key, SharedToken token) {
        cache.put(key, token);
    }

    /** Not atomic: a token stored by another instance between the check and the eviction is lost (and refetched). */
    @Override
    public void remove(String key, String tokenValue) {
        SharedToken stored = cache.get(key, SharedToken.class);
        if (stored != null && stored.value().equals(tokenValue)) {
            cache.evict(key);
        }
    }

    @Override
    public String toString() {
        return "SpringCacheTokenStore[" + cache.getName() + "]";
    }
}

package io.github.reqhelme.client.cache;

/**
 * Storage for GET responses. The built-in {@link InMemoryResponseCache} is bounded and local; other
 * implementations (Caffeine, Redis, Spring Cache) plug in here.
 *
 * <p>Keys already contain the request identity (credentials, partition, representation), so an
 * implementation never needs to inspect them. Calls happen on request threads inside the request
 * deadline: implementations must be thread-safe and fast. A remote store must apply its own short
 * timeout; ReqHelme never waits for a cache beyond the request deadline, and a fallback after the
 * deadline only uses what {@link #get} returns immediately.
 */
public interface ResponseCache {

    /** The entry for {@code key}, or {@code null}. */
    CachedResponse get(String key);

    void put(String key, CachedResponse response);

    void invalidate(String key);

    void invalidateAll();

    /**
     * Whether entries are visible to other processes or users. Shared caches never store
     * {@code Cache-Control: private} responses.
     */
    default boolean isShared() {
        return false;
    }
}

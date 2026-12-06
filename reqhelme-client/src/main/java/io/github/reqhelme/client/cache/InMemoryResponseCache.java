package io.github.reqhelme.client.cache;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Bounded, least-recently-used in-memory cache. Limits: entry count (functional setting) plus fixed
 * internal byte limits: 64 MiB in total, 1 MiB per entry. Oversized entries are not stored.
 * Thread-safe.
 */
public final class InMemoryResponseCache implements ResponseCache {

    static final long MAX_TOTAL_BYTES = 64L * 1024 * 1024;
    public static final int MAX_ENTRY_BYTES = 1024 * 1024;

    private final int maxEntries;
    private final LinkedHashMap<String, CachedResponse> entries = new LinkedHashMap<>(16, 0.75f, true);
    private long totalBytes;

    public InMemoryResponseCache(int maxEntries) {
        if (maxEntries < 1) {
            throw new IllegalArgumentException("maxEntries must be >= 1");
        }
        this.maxEntries = maxEntries;
    }

    /** 1000 entries. */
    public static InMemoryResponseCache create() {
        return new InMemoryResponseCache(1000);
    }

    @Override
    public synchronized CachedResponse get(String key) {
        return entries.get(key);
    }

    @Override
    public synchronized void put(String key, CachedResponse response) {
        long size = response.sizeBytes();
        if (response.body().length > MAX_ENTRY_BYTES || size > MAX_TOTAL_BYTES) {
            return;
        }
        CachedResponse previous = entries.put(key, response);
        if (previous != null) {
            totalBytes -= previous.sizeBytes();
        }
        totalBytes += size;
        Iterator<Map.Entry<String, CachedResponse>> eldest = entries.entrySet().iterator();
        while ((entries.size() > maxEntries || totalBytes > MAX_TOTAL_BYTES) && eldest.hasNext()) {
            Map.Entry<String, CachedResponse> entry = eldest.next();
            if (entry.getKey().equals(key)) {
                continue;
            }
            totalBytes -= entry.getValue().sizeBytes();
            eldest.remove();
        }
    }

    @Override
    public synchronized void invalidate(String key) {
        CachedResponse removed = entries.remove(key);
        if (removed != null) {
            totalBytes -= removed.sizeBytes();
        }
    }

    @Override
    public synchronized void invalidateAll() {
        entries.clear();
        totalBytes = 0;
    }

    public synchronized int size() {
        return entries.size();
    }
}

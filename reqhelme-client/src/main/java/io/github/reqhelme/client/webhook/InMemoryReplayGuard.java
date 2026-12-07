package io.github.reqhelme.client.webhook;

import java.time.Clock;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * {@link ReplayGuard} for a single instance, bounded in size: when full, the oldest ids are dropped
 * first (they also expire on their own). Thread-safe.
 */
public final class InMemoryReplayGuard implements ReplayGuard {

    private final int maxEntries;
    private final Clock clock;
    private final Map<String, Instant> seen = new LinkedHashMap<>();

    private InMemoryReplayGuard(int maxEntries, Clock clock) {
        if (maxEntries < 1) {
            throw new IllegalArgumentException("maxEntries must be >= 1");
        }
        this.maxEntries = maxEntries;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public static InMemoryReplayGuard create(int maxEntries) {
        return new InMemoryReplayGuard(maxEntries, Clock.systemUTC());
    }

    public static InMemoryReplayGuard create(int maxEntries, Clock clock) {
        return new InMemoryReplayGuard(maxEntries, clock);
    }

    @Override
    public synchronized boolean firstSeen(String id, Instant keepUntil) {
        Instant now = clock.instant();
        Iterator<Instant> oldest = seen.values().iterator();
        while (oldest.hasNext() && !oldest.next().isAfter(now)) {
            oldest.remove();
        }
        Instant known = seen.get(id);
        if (known != null && known.isAfter(now)) {
            return false;
        }
        seen.remove(id);
        while (seen.size() >= maxEntries) {
            Iterator<String> first = seen.keySet().iterator();
            first.next();
            first.remove();
        }
        seen.put(id, keepUntil);
        return true;
    }

    synchronized int size() {
        return seen.size();
    }
}

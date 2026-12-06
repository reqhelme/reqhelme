package io.github.reqhelme.client.internal;

import io.github.reqhelme.client.transport.HttpTransport;
import io.github.reqhelme.client.transport.TransportOptions;
import io.github.reqhelme.client.transport.jdk.JdkHttpTransport;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Reference-counted JDK transports keyed by {@link TransportOptions}. Clients with equal options
 * share one connection pool; a pool is closed when its last client closes. The registry only
 * holds pools that are in use, so its size is bounded by the number of distinct configurations.
 */
final class TransportRegistry {

    static final TransportRegistry SHARED = new TransportRegistry();

    /** A transport plus the action that releases this client's reference to it. */
    record Lease(HttpTransport transport, Runnable release) {
    }

    private static final class Entry {
        final JdkHttpTransport transport;
        int references;

        Entry(JdkHttpTransport transport) {
            this.transport = transport;
        }
    }

    private final Map<Object, Entry> entries = new HashMap<>();

    /**
     * @param isolationKey {@code null} to share with equal options; any unique object to get a
     *                     dedicated pool (e.g. for an isolated resource group)
     */
    Lease acquire(TransportOptions options, Object isolationKey) {
        if (isolationKey == null && options.equals(TransportOptions.DEFAULTS)) {
            return new Lease(JdkHttpTransport.shared(), () -> { });
        }
        Object key = isolationKey == null ? options : List.of(options, isolationKey);
        Entry entry;
        synchronized (this) {
            entry = entries.get(key);
            if (entry == null) {
                entry = new Entry(JdkHttpTransport.create(options));
                entries.put(key, entry);
            }
            entry.references++;
        }
        AtomicBoolean released = new AtomicBoolean();
        return new Lease(entry.transport, () -> {
            if (released.compareAndSet(false, true)) {
                release(key);
            }
        });
    }

    private void release(Object key) {
        JdkHttpTransport toClose = null;
        synchronized (this) {
            Entry entry = entries.get(key);
            if (entry != null && --entry.references == 0) {
                entries.remove(key);
                toClose = entry.transport;
            }
        }
        if (toClose != null) {
            toClose.close();
        }
    }

    synchronized int size() {
        return entries.size();
    }
}

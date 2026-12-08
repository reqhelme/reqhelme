package io.github.reqhelme.client.webhook;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.remote.RemoteOperation;
import io.github.reqhelme.client.remote.RemoteOperationPolicy;
import io.github.reqhelme.client.remote.RemoteState;

import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadFactory;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Connects provider callbacks to {@link RemoteOperation}s, so an operation finishes as soon as the
 * provider reports it instead of at the next poll.
 *
 * <pre>{@code
 * OperationCallbacks callbacks = OperationCallbacks.create(store);   // store optional
 *
 * RemoteOperation<Job> op = RemoteOperation.submit(client, request, policy);
 * callbacks.register(jobId, op);
 *
 * // in the webhook endpoint, after WebhookVerifier.verify(...)
 * callbacks.signal(jobIdFromPayload);
 * }</pre>
 *
 * <p>A callback is treated as a hint, never as the result: {@link #signal} polls the operation's
 * status resource right away and the operation settles from that authoritative answer. A forged or
 * replayed callback therefore cannot complete an operation, though verifying webhooks is still
 * required to avoid needless polls. Signals return immediately; the poll runs on a virtual thread.
 *
 * <p>With an {@link OperationStore}, registered operations are persisted and removed once settled,
 * and {@link #restore} resumes them after a restart. Thread-safe.
 */
public final class OperationCallbacks {

    private static final Logger LOG = Logger.getLogger(OperationCallbacks.class.getName());
    private static final ThreadFactory THREADS = Thread.ofVirtual().name("reqhelme-callback-", 0).factory();
    private static final Executor SIGNALS = command -> THREADS.newThread(command).start();
    private static final int DEFAULT_MAX_PENDING = 10_000;

    private final Map<String, RemoteOperation<?>> pending = new ConcurrentHashMap<>();
    private final OperationStore store;
    private final int maxPending;
    private final Clock clock;

    private OperationCallbacks(OperationStore store, int maxPending, Clock clock) {
        if (maxPending < 1) {
            throw new IllegalArgumentException("maxPending must be >= 1");
        }
        this.store = store;
        this.maxPending = maxPending;
        this.clock = clock;
    }

    /** In memory only. */
    public static OperationCallbacks create() {
        return new OperationCallbacks(null, DEFAULT_MAX_PENDING, Clock.systemUTC());
    }

    /** Persists pending operations in {@code store}. */
    public static OperationCallbacks create(OperationStore store) {
        return new OperationCallbacks(Objects.requireNonNull(store, "store"), DEFAULT_MAX_PENDING, Clock.systemUTC());
    }

    public static OperationCallbacks create(OperationStore store, int maxPending, Clock clock) {
        return new OperationCallbacks(store, maxPending, Objects.requireNonNull(clock, "clock"));
    }

    /**
     * Registers {@code operation} under {@code key}, the identifier the provider's callbacks carry.
     * An operation that already finished (for example answered at submission) is not registered.
     *
     * @throws IllegalStateException if the key is already registered or too many operations are pending
     */
    public void register(String key, RemoteOperation<?> operation) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(operation, "operation");
        if (operation.isDone()) {
            return;
        }
        purgeSettled();
        if (pending.size() >= maxPending) {
            throw new IllegalStateException("Too many pending operations (" + maxPending + ")");
        }
        if (pending.putIfAbsent(key, operation) != null) {
            throw new IllegalStateException("An operation is already registered for this key");
        }
        if (store != null) {
            store.save(new OperationStore.PendingOperation(key, operation.statusUri(), clock.instant()));
        }
        if (operation.isDone()) {
            forget(key);
        }
    }

    /**
     * Handles a callback for {@code key}: polls the operation now, in the background.
     *
     * @return {@code false} if no operation is registered for the key (e.g. already settled)
     */
    public boolean signal(String key) {
        RemoteOperation<?> operation = pending.get(key);
        if (operation == null) {
            return false;
        }
        SIGNALS.execute(() -> {
            try {
                RemoteState state = operation.pollNow();
                if (state != RemoteState.PENDING || operation.isDone()) {
                    forget(key);
                }
            } catch (RuntimeException e) {
                LOG.log(Level.FINE, "Poll after callback failed; regular polling continues", e);
                if (operation.isDone()) {
                    forget(key);
                }
            }
        });
        return true;
    }

    /** The operation registered under {@code key}, if still pending. */
    public Optional<RemoteOperation<?>> operation(String key) {
        return Optional.ofNullable(pending.get(key));
    }

    public int pendingCount() {
        purgeSettled();
        return pending.size();
    }

    /**
     * Resumes every operation in the store with {@code client} and {@code policy} and registers it
     * again. Call once at startup.
     *
     * @return the number of resumed operations
     */
    public <S> int restore(ReqHelmeClient client, RemoteOperationPolicy<S> policy) {
        if (store == null) {
            throw new IllegalStateException("No OperationStore configured");
        }
        int restored = 0;
        for (OperationStore.PendingOperation saved : store.pending()) {
            if (pending.containsKey(saved.key())) {
                continue;
            }
            pending.put(saved.key(), RemoteOperation.resume(client, saved.statusUri(), policy));
            restored++;
        }
        return restored;
    }

    private void purgeSettled() {
        pending.forEach((key, operation) -> {
            if (operation.isDone()) {
                forget(key);
            }
        });
    }

    private void forget(String key) {
        if (pending.remove(key) != null && store != null) {
            try {
                store.remove(key);
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Could not remove a settled operation from the store", e);
            }
        }
    }
}

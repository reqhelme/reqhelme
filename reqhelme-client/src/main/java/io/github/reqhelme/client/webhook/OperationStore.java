package io.github.reqhelme.client.webhook;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Persists pending remote operations so they survive a restart: after startup,
 * {@link OperationCallbacks#restore} resumes them from their status URIs. Implement it on the
 * application's database or cache. Only keys and status URIs are stored, never request bodies or
 * credentials.
 */
public interface OperationStore {

    /**
     * @param key       the correlation key callbacks refer to (e.g. the provider's operation id)
     * @param statusUri where the operation's status is polled
     * @param createdAt when the operation was registered
     */
    record PendingOperation(String key, URI statusUri, Instant createdAt) {

        public PendingOperation {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(statusUri, "statusUri");
            Objects.requireNonNull(createdAt, "createdAt");
        }
    }

    void save(PendingOperation operation);

    void remove(String key);

    /** Every operation saved and not yet removed. */
    List<PendingOperation> pending();
}

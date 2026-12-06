package io.github.reqhelme.core;

/**
 * Handle for an installed callback or scheduled task. Unregistering is idempotent and must be
 * cheap and non-blocking.
 */
@FunctionalInterface
public interface Registration extends AutoCloseable {

    Registration NOOP = () -> { };

    void unregister();

    @Override
    default void close() {
        unregister();
    }
}

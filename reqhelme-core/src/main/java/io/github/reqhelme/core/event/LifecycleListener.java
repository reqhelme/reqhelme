package io.github.reqhelme.core.event;

/**
 * Receives lifecycle events synchronously on the executing thread. Implementations must be fast,
 * non-blocking and must not throw; exceptions are caught and ignored so observability can never
 * break business execution. When no listener is configured no events are allocated.
 */
@FunctionalInterface
public interface LifecycleListener {

    LifecycleListener NOOP = event -> { };

    void onEvent(LifecycleEvent event);

    /** Combines listeners, preserving order. */
    static LifecycleListener composite(LifecycleListener... listeners) {
        LifecycleListener[] copy = listeners.clone();
        return event -> {
            for (LifecycleListener listener : copy) {
                try {
                    listener.onEvent(event);
                } catch (RuntimeException ignored) {
                    // observability must never break execution
                }
            }
        };
    }
}

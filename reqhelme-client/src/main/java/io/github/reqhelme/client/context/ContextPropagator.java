package io.github.reqhelme.client.context;

import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Carries thread-bound context (MDC, tenant, security, trace) from the thread that submits an
 * async request to the worker that executes it.
 *
 * <p>{@link #capture()} runs on the submitting thread at submission time. {@link Snapshot#restore()}
 * runs on the worker before execution, and the returned {@link Scope} is closed afterwards,
 * restoring whatever the worker had before. It never just clears it. Synchronous calls run on
 * the caller's thread and need no propagation.
 *
 * <p>Snapshots must be immutable copies; never capture live mutable objects such as a servlet
 * request.
 */
public interface ContextPropagator {

    Snapshot capture();

    /** Captured state. */
    @FunctionalInterface
    interface Snapshot {
        Scope restore();
    }

    /** Restores the worker's previous state when closed. */
    @FunctionalInterface
    interface Scope extends AutoCloseable {
        Scope NOOP = () -> { };

        @Override
        void close();
    }

    /** Propagates the value of a {@link ThreadLocal}. The value itself must be immutable or a copy. */
    static <T> ContextPropagator threadLocal(ThreadLocal<T> threadLocal) {
        Objects.requireNonNull(threadLocal, "threadLocal");
        return () -> {
            T captured = threadLocal.get();
            return () -> {
                T previous = threadLocal.get();
                if (captured == null) {
                    threadLocal.remove();
                } else {
                    threadLocal.set(captured);
                }
                return () -> {
                    if (previous == null) {
                        threadLocal.remove();
                    } else {
                        threadLocal.set(previous);
                    }
                };
            };
        };
    }

    /**
     * Generic adapter for map-based contexts such as SLF4J's MDC:
     * {@code ContextPropagator.ofMap(MDC::getCopyOfContextMap, MDC::setContextMap, MDC::clear)}.
     */
    static ContextPropagator ofMap(Supplier<Map<String, String>> getCopy,
                                   java.util.function.Consumer<Map<String, String>> set, Runnable clear) {
        Objects.requireNonNull(getCopy, "getCopy");
        Objects.requireNonNull(set, "set");
        Objects.requireNonNull(clear, "clear");
        return () -> {
            Map<String, String> captured = copy(getCopy.get());
            return () -> {
                Map<String, String> previous = copy(getCopy.get());
                apply(captured, set, clear);
                return () -> apply(previous, set, clear);
            };
        };
    }

    private static Map<String, String> copy(Map<String, String> map) {
        return map == null ? null : Map.copyOf(map);
    }

    private static void apply(Map<String, String> map, java.util.function.Consumer<Map<String, String>> set,
                              Runnable clear) {
        if (map == null || map.isEmpty()) {
            clear.run();
        } else {
            set.accept(map);
        }
    }
}

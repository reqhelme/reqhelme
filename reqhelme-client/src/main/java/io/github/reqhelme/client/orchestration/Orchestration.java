package io.github.reqhelme.client.orchestration;

import io.github.reqhelme.client.context.ContextPropagator;
import io.github.reqhelme.client.http.HttpHeaders;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadFactory;

/** Shared defaults for orchestration helpers. */
final class Orchestration {

    static final HttpHeaders NO_HEADERS = HttpHeaders.empty();
    static final Map<String, Object> NO_ATTRIBUTES = Map.of();

    private static final ThreadFactory THREADS = Thread.ofVirtual().name("reqhelme-orchestration-", 0).factory();

    /** One virtual thread per task; steps that wait on HTTP never starve a pool or each other. */
    static final Executor VIRTUAL_THREADS = command -> THREADS.newThread(command).start();

    private Orchestration() {
    }

    /** Captures context now and restores it around {@code task} on whichever thread runs it. */
    static Runnable propagating(List<ContextPropagator> propagators, Runnable task) {
        if (propagators.isEmpty()) {
            return task;
        }
        List<ContextPropagator.Snapshot> snapshots = new ArrayList<>(propagators.size());
        for (ContextPropagator propagator : propagators) {
            snapshots.add(propagator.capture());
        }
        return () -> {
            List<ContextPropagator.Scope> scopes = new ArrayList<>(snapshots.size());
            try {
                for (ContextPropagator.Snapshot snapshot : snapshots) {
                    scopes.add(snapshot.restore());
                }
                task.run();
            } finally {
                for (int i = scopes.size() - 1; i >= 0; i--) {
                    try {
                        scopes.get(i).close();
                    } catch (RuntimeException ignored) {
                        // keep restoring the remaining propagators
                    }
                }
            }
        };
    }
}

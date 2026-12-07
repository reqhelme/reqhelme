package io.github.reqhelme.client.orchestration;

import io.github.reqhelme.core.CancellationReason;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Future whose cancellation cancels the scope its work runs in. */
final class ScopedFuture<V> extends CompletableFuture<V> {

    private final RequestScope scope;

    ScopedFuture(RequestScope scope) {
        this.scope = scope;
    }

    @Override
    public boolean cancel(boolean mayInterruptIfRunning) {
        boolean cancelled = super.cancel(mayInterruptIfRunning);
        if (cancelled && scope != null) {
            scope.cancel(CancellationReason.CALLER);
        }
        return cancelled;
    }

    @Override
    public Executor defaultExecutor() {
        return Orchestration.VIRTUAL_THREADS;
    }

    @Override
    public <U> CompletableFuture<U> newIncompleteFuture() {
        return new ScopedFuture<>(null);
    }
}

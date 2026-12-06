package io.github.reqhelme.client.internal;

import io.github.reqhelme.core.CancellationReason;
import io.github.reqhelme.core.ExecutionContext;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * Cancelling this future cancels the underlying request. Async continuations default to virtual
 * threads instead of the common pool. Dependent futures do not cancel the request.
 */
final class ReqHelmeFuture<T> extends CompletableFuture<T> {

    private final ExecutionContext context;

    ReqHelmeFuture(ExecutionContext context) {
        this.context = context;
    }

    @Override
    public boolean cancel(boolean mayInterruptIfRunning) {
        boolean cancelled = super.cancel(mayInterruptIfRunning);
        if (cancelled && context != null) {
            context.cancellation().cancel(CancellationReason.CALLER);
        }
        return cancelled;
    }

    @Override
    public Executor defaultExecutor() {
        return VirtualThreadExecutor.INSTANCE;
    }

    @Override
    public <U> CompletableFuture<U> newIncompleteFuture() {
        return new ReqHelmeFuture<>(null);
    }
}

package io.github.reqhelme.client.orchestration;

import io.github.reqhelme.client.context.ContextPropagator;
import io.github.reqhelme.core.exception.ExecutorRejectedException;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Typed chain of dependent steps that share one deadline and cancellation. Each step receives the
 * previous step's result, so a step can call a different client than the one before it.
 *
 * <pre>{@code
 * Sequence<Receipt> checkout = Sequence
 *         .start("customer", () -> customers.get().uri("/customers/{id}", id).retrieve().body(Customer.class))
 *         .then("order", customer -> orders.post().uri("/orders").body(newOrder(customer)).retrieve().body(Order.class))
 *         .then("payment", order -> payments.post().uri("/payments").body(charge(order)).retrieve().body(Receipt.class));
 *
 * Receipt receipt = checkout.execute(Duration.ofSeconds(5));
 * }</pre>
 *
 * <p>A sequence is an immutable, thread-safe definition: build it once and execute it as often as
 * needed. Every execution opens a {@link RequestScope}; no step starts once that scope has expired or
 * been cancelled, and failures propagate unchanged (including exceptions mapped by the client's
 * exception handlers) unless a {@link #recover} step handles them.
 *
 * @param <T> result type of the last step
 */
public final class Sequence<T> {

    private final Sequence<?> previous;
    private final String name;
    private final Step<Object, T> step;

    private Sequence(Sequence<?> previous, String name, Step<Object, T> step) {
        this.previous = previous;
        this.name = name;
        this.step = step;
    }

    /** First step of a chain. */
    public static <T> Sequence<T> start(String name, Supplier<? extends T> first) {
        Objects.requireNonNull(first, "first");
        return new Sequence<>(null, requireName(name), (ignored, failure) -> first.get());
    }

    /** First step of a chain, named after its position. */
    public static <T> Sequence<T> start(Supplier<? extends T> first) {
        return start("step-1", first);
    }

    /** Adds a step that runs with the previous result. */
    public <R> Sequence<R> then(String name, Function<? super T, ? extends R> next) {
        Objects.requireNonNull(next, "next");
        return new Sequence<>(this, requireName(name), (value, failure) -> next.apply(cast(value)));
    }

    public <R> Sequence<R> then(Function<? super T, ? extends R> next) {
        return then("step-" + (depth() + 1), next);
    }

    /**
     * Replaces a failure of any earlier step with a value, so the chain continues. Timeouts and
     * cancellations of the sequence itself are not recoverable here.
     */
    public Sequence<T> recover(Function<? super RuntimeException, ? extends T> recovery) {
        return recover(failure -> true, recovery);
    }

    /** Like {@link #recover(Function)} but only for failures matching {@code when}. */
    public Sequence<T> recover(Predicate<? super RuntimeException> when,
                               Function<? super RuntimeException, ? extends T> recovery) {
        Objects.requireNonNull(when, "when");
        Objects.requireNonNull(recovery, "recovery");
        return new Sequence<>(this, name + "-recovery", new Step<>() {
            @Override
            public T apply(Object value, RuntimeException failure) {
                return failure == null ? cast(value) : recovery.apply(failure);
            }

            @Override
            public boolean handles(RuntimeException failure) {
                return when.test(failure);
            }
        });
    }

    /** Runs the chain on the calling thread, inside the current scope if there is one. */
    public T execute() {
        return run(null);
    }

    /** Runs the chain on the calling thread with a total budget for all steps. */
    public T execute(Duration timeout) {
        return run(Objects.requireNonNull(timeout, "timeout"));
    }

    /**
     * Runs the chain on a virtual thread. The current scope is captured now, so the chain keeps its
     * limits; cancelling the returned future cancels the running step.
     */
    public CompletableFuture<T> executeAsync(Duration timeout) {
        return executeAsync(timeout, Orchestration.VIRTUAL_THREADS);
    }

    public CompletableFuture<T> executeAsync(Duration timeout, Executor executor) {
        return executeAsync(timeout, executor, List.of());
    }

    /**
     * Runs the chain on {@code executor}, with the caller's context (MDC, ThreadLocals) captured by
     * {@code propagators} now and restored on the worker thread for every step.
     */
    public CompletableFuture<T> executeAsync(Duration timeout, Executor executor, List<ContextPropagator> propagators) {
        Objects.requireNonNull(executor, "executor");
        Objects.requireNonNull(propagators, "propagators");
        RequestScope scope = RequestScope.open(timeout, Orchestration.NO_HEADERS, Orchestration.NO_ATTRIBUTES);
        ScopedFuture<T> future = new ScopedFuture<>(scope);
        try {
            executor.execute(Orchestration.propagating(List.copyOf(propagators), () -> {
                try {
                    future.complete(scope.within(() -> runSteps(scope)));
                } catch (Throwable t) {
                    future.completeExceptionally(t);
                } finally {
                    scope.close();
                }
            }));
        } catch (RejectedExecutionException e) {
            scope.close();
            future.completeExceptionally(new ExecutorRejectedException(scope.id(), e));
        }
        return future;
    }

    /** Step names in execution order, for diagnostics. */
    public String describe() {
        return previous == null ? name : previous.describe() + " -> " + name;
    }

    private T run(Duration timeout) {
        RequestScope scope = RequestScope.open(timeout, Orchestration.NO_HEADERS, Orchestration.NO_ATTRIBUTES);
        try {
            return scope.within(() -> runSteps(scope));
        } finally {
            scope.close();
        }
    }

    private T runSteps(RequestScope scope) {
        Outcome outcome = evaluate(scope);
        if (outcome.failure != null) {
            throw outcome.failure;
        }
        return cast(outcome.value);
    }

    private Outcome evaluate(RequestScope scope) {
        Outcome input = previous == null ? Outcome.EMPTY : previous.evaluate(scope);
        if (input.failure != null && !(input.recoverable && step.handles(input.failure))) {
            return input;
        }
        scope.checkActive();
        try {
            return Outcome.value(step.apply(input.value, input.failure));
        } catch (RuntimeException e) {
            return Outcome.failure(e, !scope.isCancelled());
        }
    }

    private int depth() {
        return previous == null ? 1 : previous.depth() + 1;
    }

    private static String requireName(String name) {
        Objects.requireNonNull(name, "name");
        if (name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }
        return name;
    }

    @SuppressWarnings("unchecked")
    private static <V> V cast(Object value) {
        return (V) value;
    }

    private interface Step<I, O> {
        O apply(I value, RuntimeException failure);

        default boolean handles(RuntimeException failure) {
            return false;
        }
    }

    /** Result of evaluating the chain up to one step. Failures caused by the scope stopping are final. */
    private record Outcome(Object value, RuntimeException failure, boolean recoverable) {
        static final Outcome EMPTY = new Outcome(null, null, false);

        static Outcome value(Object value) {
            return new Outcome(value, null, false);
        }

        static Outcome failure(RuntimeException failure, boolean recoverable) {
            return new Outcome(null, failure, recoverable);
        }
    }
}

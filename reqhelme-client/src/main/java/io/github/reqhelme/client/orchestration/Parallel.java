package io.github.reqhelme.client.orchestration;

import io.github.reqhelme.client.context.ContextPropagator;
import io.github.reqhelme.core.CancellationReason;
import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.Registration;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ReqHelmeCancelledException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Runs independent steps concurrently under one deadline and returns when all have finished, the
 * group has failed fast, or the deadline has passed.
 *
 * <pre>{@code
 * Step<Customer> customer = Step.required("customer", () -> customers.get().uri("/customers/{id}", id).retrieve().body(Customer.class));
 * Step<List<Order>> orders = Step.optional("orders", () -> orders.get().uri("/orders?customer={id}", id).retrieve().body(ORDER_LIST));
 *
 * ParallelResult result = Parallel.builder().timeout(Duration.ofSeconds(2)).run(customer, orders);
 * Customer c = result.get(customer);
 * List<Order> o = result.find(orders).orElse(List.of());
 * }</pre>
 *
 * <p>Each step runs on its own virtual thread inside a child {@link RequestScope}, so there is no
 * shared pool to starve and nested groups cannot deadlock each other. When a required step fails
 * and fail-fast is on (the default), the group's scope is cancelled: in-flight requests of the
 * other steps are aborted and their threads interrupted. The call never returns later than the
 * group's deadline, even if a step ignores cancellation.
 *
 * <p>If any required step does not succeed, {@link ParallelFailureException} is thrown with the
 * partial results; otherwise the result is returned and optional failures can be inspected on it.
 */
public final class Parallel {

    private Parallel() {
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Runs the steps with default settings (fail-fast, current scope's deadline). */
    public static ParallelResult run(Step<?>... steps) {
        return builder().run(steps);
    }

    /** Group settings. Not thread-safe; may be reused for sequential runs. */
    public static final class Builder {

        private Duration timeout;
        private boolean failFast = true;
        private int maxConcurrency;
        private final List<ContextPropagator> propagators = new ArrayList<>();

        private Builder() {
        }

        /** Total budget for the group, never later than an enclosing scope's deadline. */
        public Builder timeout(Duration timeout) {
            Objects.requireNonNull(timeout, "timeout");
            if (timeout.isNegative() || timeout.isZero()) {
                throw new IllegalArgumentException("timeout must be positive");
            }
            this.timeout = timeout;
            return this;
        }

        /** Whether a failed required step cancels the others (default {@code true}). */
        public Builder failFast(boolean failFast) {
            this.failFast = failFast;
            return this;
        }

        /** Maximum steps running at once (default: all). Waiting steps count against the deadline. */
        public Builder maxConcurrency(int maxConcurrency) {
            if (maxConcurrency < 1) {
                throw new IllegalArgumentException("maxConcurrency must be >= 1");
            }
            this.maxConcurrency = maxConcurrency;
            return this;
        }

        /** Carries thread-bound context (MDC, security context, ...) from the caller into every step. */
        public Builder contextPropagator(ContextPropagator propagator) {
            propagators.add(Objects.requireNonNull(propagator, "propagator"));
            return this;
        }

        public ParallelResult run(Step<?>... steps) {
            return run(List.of(steps));
        }

        public ParallelResult run(List<? extends Step<?>> steps) {
            if (steps.isEmpty()) {
                throw new IllegalArgumentException("at least one step is required");
            }
            Set<String> names = new HashSet<>();
            for (Step<?> step : steps) {
                if (!names.add(step.name())) {
                    throw new IllegalArgumentException("Duplicate step name: " + step.name());
                }
            }
            return new Run(steps, this).execute();
        }
    }

    private static final class Run {

        private final List<? extends Step<?>> steps;
        private final boolean failFast;
        private final Semaphore permits;
        private final List<ContextPropagator> propagators;
        private final Duration timeout;
        private final Slot[] slots;
        private final CountDownLatch finished;
        private final AtomicReference<RuntimeException> trigger = new AtomicReference<>();

        Run(List<? extends Step<?>> steps, Builder builder) {
            this.steps = steps;
            this.failFast = builder.failFast;
            this.permits = builder.maxConcurrency > 0 ? new Semaphore(builder.maxConcurrency) : null;
            this.propagators = List.copyOf(builder.propagators);
            this.timeout = builder.timeout;
            this.slots = new Slot[steps.size()];
            this.finished = new CountDownLatch(steps.size());
        }

        ParallelResult execute() {
            RequestScope group = RequestScope.open(timeout, Orchestration.NO_HEADERS, Orchestration.NO_ATTRIBUTES);
            Registration interrupter = group.cancellation().onCancel(this::interruptRunning);
            try {
                group.checkActive();
                for (int i = 0; i < slots.length; i++) {
                    slots[i] = new Slot(steps.get(i));
                }
                for (Slot slot : slots) {
                    Orchestration.VIRTUAL_THREADS.execute(
                            Orchestration.propagating(propagators, () -> runStep(slot, group)));
                }
                awaitAll(group);
            } finally {
                interrupter.unregister();
                group.close();
            }
            return conclude(group);
        }

        private void awaitAll(RequestScope group) {
            try {
                boolean done = group.deadline().isBounded()
                        ? finished.await(group.deadline().remainingNanos(), TimeUnit.NANOSECONDS)
                        : awaitUnbounded();
                if (!done) {
                    group.cancel(CancellationReason.DEADLINE);
                }
            } catch (InterruptedException e) {
                group.cancel(CancellationReason.INTERRUPTED);
                Thread.currentThread().interrupt();
            }
        }

        private boolean awaitUnbounded() throws InterruptedException {
            finished.await();
            return true;
        }

        private void runStep(Slot slot, RequestScope group) {
            slot.thread = Thread.currentThread();
            boolean acquired = false;
            try {
                if (permits != null) {
                    long wait = group.deadline().isBounded() ? group.deadline().remainingNanos() : Long.MAX_VALUE;
                    acquired = permits.tryAcquire(wait, TimeUnit.NANOSECONDS);
                    if (!acquired) {
                        group.cancel(CancellationReason.DEADLINE);
                    }
                }
                if (group.isCancelled()) {
                    slot.finish(ParallelResult.StepStatus.NOT_STARTED, null, null);
                    return;
                }
                slot.start();
                Object value = group.within(slot.step::call);
                if (group.isCancelled()) {
                    // finished after the group stopped: the deadline or fail-fast decision wins
                    slot.finish(ParallelResult.StepStatus.CANCELLED, null, group.failure());
                } else {
                    slot.finish(ParallelResult.StepStatus.SUCCEEDED, value, null);
                }
            } catch (RuntimeException e) {
                onFailure(slot, group, e);
            } catch (InterruptedException e) {
                slot.finish(ParallelResult.StepStatus.NOT_STARTED, null, null);
            } finally {
                Thread.interrupted();
                slot.thread = null;
                if (acquired) {
                    permits.release();
                }
                finished.countDown();
            }
        }

        private void onFailure(Slot slot, RequestScope group, RuntimeException e) {
            boolean stoppedByGroup = group.isCancelled() && trigger.get() != e;
            if (stoppedByGroup) {
                slot.finish(ParallelResult.StepStatus.CANCELLED, null, e);
                return;
            }
            slot.finish(ParallelResult.StepStatus.FAILED, null, e);
            if (slot.step.isRequired()) {
                trigger.compareAndSet(null, e);
                if (failFast) {
                    group.cancel(CancellationReason.PARENT);
                }
            }
        }

        private void interruptRunning() {
            Thread self = Thread.currentThread();
            for (Slot slot : slots) {
                Thread thread = slot == null ? null : slot.thread;
                if (thread != null && thread != self && slot.isRunning()) {
                    thread.interrupt();
                }
            }
        }

        private ParallelResult conclude(RequestScope group) {
            Map<String, ParallelResult.StepOutcome> outcomes = new LinkedHashMap<>();
            for (Slot slot : slots) {
                outcomes.put(slot.step.name(), slot.outcome(group));
            }
            ParallelResult result = new ParallelResult(outcomes, group.elapsed());
            RuntimeException cause = trigger.get();
            boolean requiredMissing = outcomes.values().stream()
                    .anyMatch(o -> o.required() && o.status() != ParallelResult.StepStatus.SUCCEEDED);
            if (!requiredMissing) {
                return result;
            }
            if (cause == null) {
                cause = group.isCancelled() ? group.failure()
                        : new ReqHelmeCancelledException(CancellationReason.PARENT, group.id(), ExecutionPhase.PREPARE,
                        RemoteOutcome.UNKNOWN, null);
            }
            ParallelFailureException failure = new ParallelFailureException(
                    "Parallel group failed: " + describe(outcomes), cause, result);
            for (ParallelResult.StepOutcome outcome : outcomes.values()) {
                if (outcome.failure() != null && outcome.failure() != cause) {
                    failure.addSuppressed(outcome.failure());
                }
            }
            throw failure;
        }

        private static String describe(Map<String, ParallelResult.StepOutcome> outcomes) {
            StringBuilder sb = new StringBuilder();
            outcomes.values().forEach(o -> {
                if (!sb.isEmpty()) {
                    sb.append(", ");
                }
                sb.append(o.name()).append('=').append(o.status());
            });
            return sb.toString();
        }
    }

    /** Per-step state; the first terminal transition wins so late finishers cannot overwrite a timeout. */
    private static final class Slot {

        private final Step<?> step;
        private final AtomicReference<ParallelResult.StepOutcome> outcome = new AtomicReference<>();
        private volatile Thread thread;
        private volatile long startNanos = -1L;

        Slot(Step<?> step) {
            this.step = step;
        }

        void start() {
            startNanos = System.nanoTime();
        }

        boolean isRunning() {
            return startNanos >= 0 && outcome.get() == null;
        }

        void finish(ParallelResult.StepStatus status, Object value, RuntimeException failure) {
            outcome.compareAndSet(null, new ParallelResult.StepOutcome(step.name(), step.isRequired(), status, value,
                    failure, elapsed()));
        }

        ParallelResult.StepOutcome outcome(RequestScope group) {
            ParallelResult.StepOutcome done = outcome.get();
            if (done != null) {
                return done;
            }
            // Still running after the deadline or cancellation: report it as stopped now.
            ParallelResult.StepStatus status = startNanos >= 0 ? ParallelResult.StepStatus.CANCELLED
                    : ParallelResult.StepStatus.NOT_STARTED;
            outcome.compareAndSet(null, new ParallelResult.StepOutcome(step.name(), step.isRequired(), status, null,
                    group.failure(), elapsed()));
            return outcome.get();
        }

        private Duration elapsed() {
            long start = startNanos;
            return start < 0 ? Duration.ZERO : Duration.ofNanos(System.nanoTime() - start);
        }
    }
}

package io.github.reqhelme.client.orchestration;

import io.github.reqhelme.client.context.ContextPropagator;
import io.github.reqhelme.core.CancellationReason;
import io.github.reqhelme.core.DeadlineScheduler;
import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.Registration;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.AdmissionRejectedException;
import io.github.reqhelme.core.exception.ExecutorRejectedException;
import io.github.reqhelme.core.exception.ReqHelmeCancelledException;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import io.github.reqhelme.core.exception.TimeoutKind;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Runs tasks with the same key one after another, in the order they were accepted, while tasks
 * with different keys run concurrently.
 *
 * <pre>{@code
 * OrderedExecutor perAccount = OrderedExecutor.builder().name("ledger").build();
 * perAccount.submit(accountId, () -> ledger.post().uri("/entries").body(entry).retrieve().toBodilessEntity());
 * }</pre>
 *
 * <p>Guarantees and limits:
 * <ul>
 *   <li>The ordering point is acceptance: the order in which {@code submit} calls for a key returned.
 *       Concurrent submissions for one key from different threads have no defined relative order.</li>
 *   <li>Ordering is local to this instance. It says nothing about the order in which a remote system
 *       applies the requests, and nothing across JVMs.</li>
 *   <li>Waiting tasks hold no thread: a key's next task is started only when the previous one
 *       finishes. Retries of a task happen inside the task and keep its position.</li>
 *   <li>Queues are bounded per key and in total, the number of keys is bounded, and a key's state
 *       is removed as soon as it has no running or queued task.</li>
 *   <li>A task that waits longer than the queue timeout, or whose scope expires or is cancelled
 *       while queued, fails without running and the key moves on.</li>
 *   <li>After a failed task the key continues by default; {@link FailurePolicy#HALT_KEY} fails the
 *       tasks queued behind it instead. New submissions for the key are accepted again afterwards.</li>
 * </ul>
 *
 * <p>Each task runs inside a child of the submitter's {@link RequestScope} (if any), so its
 * deadline includes time spent queued. Cancelling the returned future removes a queued task or
 * cancels the requests of a running one. Thread-safe.
 */
public final class OrderedExecutor implements AutoCloseable {

    /** What happens to queued tasks of a key after one of its tasks fails. */
    public enum FailurePolicy {
        /** Later tasks run normally. */
        CONTINUE,
        /** Tasks already queued for the key fail with a cancellation caused by the failure. */
        HALT_KEY
    }

    private static final int QUEUED = 0;
    private static final int RUNNING = 1;
    private static final int DONE = 2;

    private final String name;
    private final int maxKeys;
    private final int maxQueuedPerKey;
    private final int maxQueued;
    private final Duration queueTimeout;
    private final Duration taskTimeout;
    private final FailurePolicy failurePolicy;
    private final Executor executor;
    private final List<ContextPropagator> propagators;
    private final ConcurrentHashMap<Object, KeyState> keys = new ConcurrentHashMap<>();
    private final AtomicInteger queued = new AtomicInteger();
    private volatile boolean closed;

    private OrderedExecutor(Builder builder) {
        this.name = builder.name;
        this.maxKeys = builder.maxKeys;
        this.maxQueuedPerKey = builder.maxQueuedPerKey;
        this.maxQueued = builder.maxQueued;
        this.queueTimeout = builder.queueTimeout;
        this.taskTimeout = builder.taskTimeout;
        this.failurePolicy = builder.failurePolicy;
        this.executor = builder.executor;
        this.propagators = List.copyOf(builder.propagators);
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * Accepts a task for {@code key}.
     *
     * @return completes with the task's result, or exceptionally with its failure, a queue
     * timeout, a cancellation or {@link AdmissionRejectedException} when limits are reached
     */
    public <T> CompletableFuture<T> submit(Object key, Supplier<? extends T> task) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(task, "task");
        if (closed) {
            return CompletableFuture.failedFuture(rejected("executor is closed"));
        }
        RequestScope scope = RequestScope.open(taskTimeout, Orchestration.NO_HEADERS, Orchestration.NO_ATTRIBUTES);
        Task<T> entry = new Task<>(key, task, scope);
        entry.body = Orchestration.propagating(propagators, () -> run(key, entry));
        String[] rejection = new String[1];
        Task<?>[] startNow = new Task<?>[1];
        keys.compute(key, (k, state) -> {
            KeyState current = state;
            if (current == null) {
                if (keys.size() >= maxKeys) {
                    rejection[0] = "too many active keys (max " + maxKeys + ")";
                    return null;
                }
                current = new KeyState();
            }
            if (current.running == null) {
                current.running = entry;
                startNow[0] = entry;
                return current;
            }
            if (current.queue.size() >= maxQueuedPerKey) {
                rejection[0] = "key queue is full (max " + maxQueuedPerKey + ")";
                return current;
            }
            if (queued.incrementAndGet() > maxQueued) {
                queued.decrementAndGet();
                rejection[0] = "executor queue is full (max " + maxQueued + ")";
                return current;
            }
            current.queue.addLast(entry);
            return current;
        });
        if (rejection[0] != null) {
            scope.close();
            return CompletableFuture.failedFuture(rejected(rejection[0]));
        }
        entry.watch();
        if (startNow[0] != null) {
            start(key, startNow[0]);
        }
        return entry.future;
    }

    /** Keys with a running or queued task. */
    public int activeKeys() {
        return keys.size();
    }

    /** Tasks waiting behind a running task of the same key. */
    public int queuedTasks() {
        return queued.get();
    }

    public String name() {
        return name;
    }

    /** Stops accepting tasks; accepted tasks still run. */
    @Override
    public void close() {
        closed = true;
    }

    /** Stops accepting tasks, fails queued ones and cancels the requests of running ones. */
    public void shutdownNow() {
        closed = true;
        for (Object key : List.copyOf(keys.keySet())) {
            List<Task<?>> drained = new ArrayList<>();
            Task<?>[] running = new Task<?>[1];
            keys.computeIfPresent(key, (k, state) -> {
                drained.addAll(state.queue);
                queued.addAndGet(-state.queue.size());
                state.queue.clear();
                running[0] = state.running;
                return state;
            });
            for (Task<?> task : drained) {
                task.abandon(new ReqHelmeCancelledException(CancellationReason.SHUTDOWN, task.scope.id(),
                        ExecutionPhase.QUEUED, RemoteOutcome.NOT_SENT, null));
            }
            if (running[0] != null) {
                running[0].scope.cancel(CancellationReason.SHUTDOWN);
            }
        }
    }

    /** Starts {@code task}, moving on to the key's next task if it cannot be started. */
    private void start(Object key, Task<?> task) {
        Task<?> next = task;
        while (next != null) {
            Task<?> current = next;
            try {
                executor.execute(current.body);
                return;
            } catch (RejectedExecutionException e) {
                current.abandon(new ExecutorRejectedException(current.scope.id(), e));
                next = advance(key, false);
            }
        }
    }

    private void run(Object key, Task<?> task) {
        boolean failed = false;
        try {
            if (task.begin()) {
                failed = !task.execute();
            }
        } finally {
            start(key, advance(key, failed));
        }
    }

    /** Releases the key's running slot and returns the next task to start, if any. */
    private Task<?> advance(Object key, boolean failed) {
        List<Task<?>> halted = new ArrayList<>();
        Task<?>[] next = new Task<?>[1];
        keys.computeIfPresent(key, (k, state) -> {
            if (failed && failurePolicy == FailurePolicy.HALT_KEY) {
                halted.addAll(state.queue);
                queued.addAndGet(-state.queue.size());
                state.queue.clear();
            }
            Task<?> candidate;
            while ((candidate = state.queue.pollFirst()) != null) {
                queued.decrementAndGet();
                if (candidate.isQueued()) {
                    break;
                }
            }
            if (candidate == null) {
                return null;
            }
            state.running = candidate;
            next[0] = candidate;
            return state;
        });
        for (Task<?> task : halted) {
            task.abandon(new ReqHelmeCancelledException(CancellationReason.PARENT, task.scope.id(),
                    ExecutionPhase.QUEUED, RemoteOutcome.NOT_SENT, null));
        }
        return next[0];
    }

    /** Removes a task that stopped while queued so it does not hold a queue slot. */
    private void dequeue(Task<?> task) {
        keys.computeIfPresent(task.key, (k, state) -> {
            if (state.queue.remove(task)) {
                queued.decrementAndGet();
            }
            return state;
        });
    }

    private AdmissionRejectedException rejected(String detail) {
        return new AdmissionRejectedException(name, detail, null);
    }

    private static final class KeyState {
        private final ArrayDeque<Task<?>> queue = new ArrayDeque<>();
        private Task<?> running;
    }

    private final class Task<T> {

        private final Object key;
        private final Supplier<? extends T> work;
        private final RequestScope scope;
        private final ScopedFuture<T> future;
        private Runnable body;
        private final AtomicInteger state = new AtomicInteger(QUEUED);
        private final long acceptedNanos = System.nanoTime();
        private volatile Registration queueTimer = Registration.NOOP;
        private volatile Registration scopeWatch = Registration.NOOP;

        Task(Object key, Supplier<? extends T> work, RequestScope scope) {
            this.key = key;
            this.work = work;
            this.scope = scope;
            this.future = new ScopedFuture<>(scope);
        }

        /** Fails the task if its scope stops or the queue timeout passes before it starts. */
        void watch() {
            scopeWatch = scope.cancellation().onCancel(() -> abandon(scope.failure()));
            if (queueTimeout != null && isQueued()) {
                queueTimer = DeadlineScheduler.shared().schedule(() -> abandon(new ReqHelmeTimeoutException(
                        TimeoutKind.EXECUTOR_QUEUE, queueTimeout, Duration.ofNanos(System.nanoTime() - acceptedNanos),
                        scope.id(), ExecutionPhase.QUEUED, RemoteOutcome.NOT_SENT, null)), queueTimeout.toNanos());
            }
        }

        boolean isQueued() {
            return state.get() == QUEUED;
        }

        boolean begin() {
            if (!state.compareAndSet(QUEUED, RUNNING)) {
                return false;
            }
            queueTimer.unregister();
            return true;
        }

        /** Runs the work in the task's scope; returns {@code false} if it failed. */
        boolean execute() {
            try {
                T value = scope.within(work::get);
                future.complete(value);
                return true;
            } catch (Throwable t) {
                future.completeExceptionally(t);
                return false;
            } finally {
                state.set(DONE);
                release();
            }
        }

        /** Fails the task if it has not started; user callbacks never run on the timer thread. */
        void abandon(RuntimeException failure) {
            if (!state.compareAndSet(QUEUED, DONE)) {
                return;
            }
            release();
            dequeue(this);
            Orchestration.VIRTUAL_THREADS.execute(() -> future.completeExceptionally(failure));
        }

        private void release() {
            queueTimer.unregister();
            scopeWatch.unregister();
            scope.close();
        }
    }

    /** Executor settings. Not thread-safe. */
    public static final class Builder {

        private String name = "ordered";
        private int maxKeys = 10_000;
        private int maxQueuedPerKey = 1_000;
        private int maxQueued = 100_000;
        private Duration queueTimeout = Duration.ofSeconds(30);
        private Duration taskTimeout;
        private FailurePolicy failurePolicy = FailurePolicy.CONTINUE;
        private Executor executor = Orchestration.VIRTUAL_THREADS;
        private final List<ContextPropagator> propagators = new ArrayList<>();

        private Builder() {
        }

        /** Name used in rejection messages and diagnostics. */
        public Builder name(String name) {
            this.name = Objects.requireNonNull(name, "name");
            return this;
        }

        /** Maximum keys with running or queued work (default 10,000). */
        public Builder maxKeys(int maxKeys) {
            this.maxKeys = positive(maxKeys, "maxKeys");
            return this;
        }

        /** Maximum tasks waiting behind one key (default 1,000). */
        public Builder maxQueuedPerKey(int maxQueuedPerKey) {
            this.maxQueuedPerKey = positive(maxQueuedPerKey, "maxQueuedPerKey");
            return this;
        }

        /** Maximum waiting tasks across all keys (default 100,000). */
        public Builder maxQueued(int maxQueued) {
            this.maxQueued = positive(maxQueued, "maxQueued");
            return this;
        }

        /** How long a task may wait for its turn (default 30s); {@code null} waits for the scope's deadline. */
        public Builder queueTimeout(Duration queueTimeout) {
            this.queueTimeout = queueTimeout == null ? null : positive(queueTimeout, "queueTimeout");
            return this;
        }

        /** Total budget of each task from acceptance, including queue time (default: none beyond the scope's). */
        public Builder taskTimeout(Duration taskTimeout) {
            this.taskTimeout = taskTimeout == null ? null : positive(taskTimeout, "taskTimeout");
            return this;
        }

        public Builder failurePolicy(FailurePolicy failurePolicy) {
            this.failurePolicy = Objects.requireNonNull(failurePolicy, "failurePolicy");
            return this;
        }

        /** Runs tasks on {@code executor} instead of a virtual thread per task. Not closed by this class. */
        public Builder executor(Executor executor) {
            this.executor = Objects.requireNonNull(executor, "executor");
            return this;
        }

        /** Carries thread-bound context from the submitting thread into each task. */
        public Builder contextPropagator(ContextPropagator propagator) {
            propagators.add(Objects.requireNonNull(propagator, "propagator"));
            return this;
        }

        public OrderedExecutor build() {
            return new OrderedExecutor(this);
        }

        private static int positive(int value, String name) {
            if (value < 1) {
                throw new IllegalArgumentException(name + " must be >= 1");
            }
            return value;
        }

        private static Duration positive(Duration value, String name) {
            if (value.isNegative() || value.isZero()) {
                throw new IllegalArgumentException(name + " must be positive");
            }
            return value;
        }
    }
}

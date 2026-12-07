package io.github.reqhelme.core;

import io.github.reqhelme.core.exception.AdmissionRejectedException;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Bounded admission: at most {@code limit} executing requests and at most {@code maxQueued} waiting
 * callers. Waiting is deadline- and cancellation-aware; waiters beyond the queue bound are rejected
 * immediately (no unbounded queues, no unbounded virtual-thread flood).
 *
 * <p>Free permits go to waiters by {@link RequestPriority} (taken from the request's
 * {@link ExecutionContext}), first-come first-served within a priority. A waiter gains one priority
 * level for every {@link #AGING_STEP} it has waited, so low priorities are never starved. The limit
 * can be changed at runtime (adaptive concurrency); lowering it takes effect as permits are returned.
 *
 * <p>Permits are released exactly once via {@link Permit#close()}.
 */
public final class ConcurrencyLimiter {

    /** Waiting this long counts as one priority level higher. */
    public static final Duration AGING_STEP = Duration.ofMillis(500);

    /** Waiters re-check cancellation at least this often. */
    private static final long WAIT_SLICE_NANOS = TimeUnit.MILLISECONDS.toNanos(50);
    private static final long AGING_NANOS = AGING_STEP.toNanos();
    private static final RequestPriority[] PRIORITIES = RequestPriority.values();

    private final String name;
    private final int maxQueued;
    private final ReentrantLock lock = new ReentrantLock();
    private final List<ArrayDeque<Waiter>> queues;
    private volatile int limit;
    private volatile int active;
    private volatile int waiting;

    public ConcurrencyLimiter(String name, int maxConcurrent, int maxQueued) {
        this.name = Objects.requireNonNull(name, "name");
        if (maxConcurrent < 1) {
            throw new IllegalArgumentException("maxConcurrent must be >= 1");
        }
        if (maxQueued < 0) {
            throw new IllegalArgumentException("maxQueued must be >= 0");
        }
        this.limit = maxConcurrent;
        this.maxQueued = maxQueued;
        List<ArrayDeque<Waiter>> perPriority = new ArrayList<>(PRIORITIES.length);
        for (int i = 0; i < PRIORITIES.length; i++) {
            perPriority.add(new ArrayDeque<>());
        }
        this.queues = List.copyOf(perPriority);
    }

    /**
     * Acquires a permit, waiting at most until the context deadline.
     *
     * @throws AdmissionRejectedException if the wait queue is full
     * @throws io.github.reqhelme.core.exception.ReqHelmeTimeoutException if the deadline expires while waiting
     * @throws io.github.reqhelme.core.exception.ReqHelmeCancelledException if cancelled or interrupted while waiting
     */
    public Permit acquire(ExecutionContext context) {
        context.checkActive();
        Waiter waiter;
        lock.lock();
        try {
            if (active < limit && waiting == 0) {
                active++;
                return new Permit();
            }
            if (waiting >= maxQueued) {
                throw new AdmissionRejectedException(name,
                        "max concurrent " + limit + " reached and wait queue full (" + maxQueued + ")",
                        context.requestId());
            }
            waiter = new Waiter(Thread.currentThread(), context.priority());
            queues.get(waiter.priority.ordinal()).addLast(waiter);
            waiting++;
        } finally {
            lock.unlock();
        }
        return await(waiter, context);
    }

    private Permit await(Waiter waiter, ExecutionContext context) {
        try {
            while (!waiter.granted) {
                context.checkActive();
                LockSupport.parkNanos(this, Math.min(context.deadline().remainingNanos(), WAIT_SLICE_NANOS));
                if (Thread.interrupted()) {
                    Thread.currentThread().interrupt();
                    context.cancellation().cancel(CancellationReason.INTERRUPTED);
                    throw context.failureFor(null);
                }
            }
            return new Permit();
        } catch (RuntimeException e) {
            abandon(waiter);
            throw e;
        }
    }

    /** Leaves the queue; a permit granted in the meantime is handed on. */
    private void abandon(Waiter waiter) {
        lock.lock();
        try {
            if (waiter.granted) {
                active--;
                dispatch();
            } else if (queues.get(waiter.priority.ordinal()).remove(waiter)) {
                waiting--;
            }
        } finally {
            lock.unlock();
        }
    }

    private void release() {
        lock.lock();
        try {
            active--;
            dispatch();
        } finally {
            lock.unlock();
        }
    }

    /** Grants free permits to the best waiters. Caller holds the lock. */
    private void dispatch() {
        while (active < limit && waiting > 0) {
            Waiter next = pollBest();
            if (next == null) {
                return;
            }
            waiting--;
            active++;
            next.granted = true;
            LockSupport.unpark(next.thread);
        }
    }

    private Waiter pollBest() {
        long now = System.nanoTime();
        int bestQueue = -1;
        long bestScore = Long.MIN_VALUE;
        for (int i = 0; i < queues.size(); i++) {
            Waiter head = queues.get(i).peekFirst();
            if (head == null) {
                continue;
            }
            // higher is better: base level plus one level per aging step waited
            long score = (long) (PRIORITIES.length - i) * AGING_NANOS + (now - head.enqueuedNanos);
            if (score > bestScore) {
                bestScore = score;
                bestQueue = i;
            }
        }
        return bestQueue < 0 ? null : queues.get(bestQueue).pollFirst();
    }

    /**
     * Changes the concurrency limit. Raising it admits waiters immediately; lowering it lets running
     * requests finish and admits new ones only once fewer than {@code newLimit} are running.
     */
    public void setLimit(int newLimit) {
        if (newLimit < 1) {
            throw new IllegalArgumentException("limit must be >= 1");
        }
        lock.lock();
        try {
            limit = newLimit;
            dispatch();
        } finally {
            lock.unlock();
        }
    }

    public String name() {
        return name;
    }

    /** The current limit. */
    public int maxConcurrent() {
        return limit;
    }

    public int maxQueued() {
        return maxQueued;
    }

    /** Currently executing (may briefly exceed the limit right after it was lowered). */
    public int inUse() {
        return active;
    }

    /** Currently waiting. */
    public int queued() {
        return waiting;
    }

    private static final class Waiter {
        private final Thread thread;
        private final RequestPriority priority;
        private final long enqueuedNanos = System.nanoTime();
        private volatile boolean granted;

        Waiter(Thread thread, RequestPriority priority) {
            this.thread = thread;
            this.priority = priority;
        }
    }

    /** A held permit; closing releases it exactly once. */
    public final class Permit implements AutoCloseable {
        private final AtomicBoolean released = new AtomicBoolean();

        private Permit() {
        }

        @Override
        public void close() {
            if (released.compareAndSet(false, true)) {
                release();
            }
        }
    }
}

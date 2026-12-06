package io.github.reqhelme.core;

import io.github.reqhelme.core.exception.AdmissionRejectedException;

import java.util.Objects;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Bounded admission: at most {@code maxConcurrent} executing requests and at most
 * {@code maxQueued} waiting callers. Waiting is deadline- and cancellation-aware; waiters beyond the
 * queue bound are rejected immediately (no unbounded queues, no unbounded virtual-thread flood).
 *
 * <p>Permits are released exactly once via {@link Permit#close()}.
 */
public final class ConcurrencyLimiter {

    /** Waiters re-check cancellation at least this often. */
    private static final long WAIT_SLICE_NANOS = TimeUnit.MILLISECONDS.toNanos(50);

    private final String name;
    private final int maxConcurrent;
    private final int maxQueued;
    private final Semaphore permits;
    private final AtomicInteger waiting = new AtomicInteger();

    public ConcurrencyLimiter(String name, int maxConcurrent, int maxQueued) {
        this.name = Objects.requireNonNull(name, "name");
        if (maxConcurrent < 1) {
            throw new IllegalArgumentException("maxConcurrent must be >= 1");
        }
        if (maxQueued < 0) {
            throw new IllegalArgumentException("maxQueued must be >= 0");
        }
        this.maxConcurrent = maxConcurrent;
        this.maxQueued = maxQueued;
        this.permits = new Semaphore(maxConcurrent);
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
        if (permits.tryAcquire()) {
            return new Permit();
        }
        if (waiting.incrementAndGet() > maxQueued) {
            waiting.decrementAndGet();
            throw new AdmissionRejectedException(name,
                    "max concurrent " + maxConcurrent + " reached and wait queue full (" + maxQueued + ")",
                    context.requestId());
        }
        try {
            while (true) {
                context.checkActive();
                long wait = Math.min(context.deadline().remainingNanos(), WAIT_SLICE_NANOS);
                if (permits.tryAcquire(wait, TimeUnit.NANOSECONDS)) {
                    return new Permit();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            context.cancellation().cancel(CancellationReason.INTERRUPTED);
            throw context.failureFor(e);
        } finally {
            waiting.decrementAndGet();
        }
    }

    public String name() {
        return name;
    }

    public int maxConcurrent() {
        return maxConcurrent;
    }

    public int maxQueued() {
        return maxQueued;
    }

    /** Currently executing (approximate, for diagnostics). */
    public int inUse() {
        return maxConcurrent - permits.availablePermits();
    }

    /** Currently waiting (approximate, for diagnostics). */
    public int queued() {
        return waiting.get();
    }

    /** A held permit; closing releases it exactly once. */
    public final class Permit implements AutoCloseable {
        private final AtomicBoolean released = new AtomicBoolean();

        private Permit() {
        }

        @Override
        public void close() {
            if (released.compareAndSet(false, true)) {
                permits.release();
            }
        }
    }
}

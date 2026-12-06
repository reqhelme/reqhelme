package io.github.reqhelme.core;

import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Independent timer used to enforce deadlines. It is never the user's executor, so deadline
 * enforcement cannot be starved by saturated application pools.
 *
 * <p>Scheduled tasks must be tiny and non-blocking (they request cancellation; the actual
 * cleanup runs on the cancelled work's own path). Cancelled tasks are removed immediately so
 * completed requests leave no dangling timers.
 */
public final class DeadlineScheduler {

    private static final AtomicInteger THREAD_SEQ = new AtomicInteger();

    private final ScheduledThreadPoolExecutor executor;

    private DeadlineScheduler(int threads) {
        this.executor = new ScheduledThreadPoolExecutor(threads, runnable -> {
            Thread thread = new Thread(runnable, "reqhelme-deadline-" + THREAD_SEQ.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        this.executor.setRemoveOnCancelPolicy(true);
        this.executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        this.executor.setContinueExistingPeriodicTasksAfterShutdownPolicy(false);
    }

    /** Process-wide shared scheduler (one daemon platform thread). */
    public static DeadlineScheduler shared() {
        return Holder.SHARED;
    }

    /** Creates a dedicated scheduler; the caller owns it and must {@link #shutdown()} it. */
    public static DeadlineScheduler create(int threads) {
        if (threads < 1) {
            throw new IllegalArgumentException("threads must be >= 1");
        }
        return new DeadlineScheduler(threads);
    }

    /** Runs {@code task} after {@code delayNanos}; the returned registration cancels it. */
    public Registration schedule(Runnable task, long delayNanos) {
        ScheduledFuture<?> future = executor.schedule(task, Math.max(0L, delayNanos), TimeUnit.NANOSECONDS);
        return () -> future.cancel(false);
    }

    /** Number of pending timers (diagnostics/tests). */
    public int pendingTasks() {
        return executor.getQueue().size();
    }

    public void shutdown() {
        if (this == Holder.SHARED) {
            throw new IllegalStateException("The shared DeadlineScheduler cannot be shut down");
        }
        executor.shutdownNow();
    }

    private static final class Holder {
        static final DeadlineScheduler SHARED = new DeadlineScheduler(1);
    }
}

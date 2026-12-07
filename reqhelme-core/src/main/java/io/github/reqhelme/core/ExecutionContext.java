package io.github.reqhelme.core;

import io.github.reqhelme.core.event.LifecycleEvent;
import io.github.reqhelme.core.event.LifecycleListener;
import io.github.reqhelme.core.exception.ReqHelmeCancelledException;
import io.github.reqhelme.core.exception.ReqHelmeException;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import io.github.reqhelme.core.exception.TimeoutKind;

import java.time.Duration;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Explicit per-logical-request execution context: id, monotonic start, hard deadline,
 * cancellation, current phase and phase timings.
 *
 * <p>The context is created at terminal invocation/submission (so executor queue time counts
 * against the deadline) and is completed exactly once. Phase transitions are performed by the
 * single thread currently executing the request; other threads (watchdog, canceller) only read
 * the volatile phase.
 */
public final class ExecutionContext {

    private static final String ID_PREFIX =
            Long.toString(ThreadLocalRandom.current().nextLong() >>> 28, 36) + '-';
    private static final AtomicLong ID_SEQUENCE = new AtomicLong();
    private static final ExecutionPhase[] PHASES = ExecutionPhase.values();

    private final String requestId;
    private final MonotonicClock clock;
    private final long startNanos;
    private final Deadline deadline;
    private final Cancellation cancellation = new Cancellation();
    private final LifecycleListener listener;
    private final long[] phaseNanos = new long[PHASES.length];
    private final AtomicBoolean completed = new AtomicBoolean();
    private final AtomicInteger attempts = new AtomicInteger();

    private volatile ExecutionPhase phase;
    private long phaseStartNanos;
    private volatile int responseStatus = -1;
    private volatile Registration watchdog = Registration.NOOP;
    private volatile Deadline attemptDeadline;
    private volatile RequestPriority priority = RequestPriority.NORMAL;

    private ExecutionContext(Deadline deadline, LifecycleListener listener, ExecutionPhase initialPhase) {
        this.requestId = ID_PREFIX + Long.toString(ID_SEQUENCE.incrementAndGet(), 36);
        this.deadline = deadline;
        this.clock = deadline.clock();
        this.listener = listener == null ? LifecycleListener.NOOP : listener;
        this.startNanos = clock.nanoTime();
        this.phase = initialPhase;
        this.phaseStartNanos = startNanos;
        emit(LifecycleEvent.Type.PHASE_STARTED, initialPhase, -1L, null);
    }

    /**
     * Starts a context with a hard total deadline.
     *
     * @param deadline     hard deadline (use {@link Deadline#after(Duration, MonotonicClock)})
     * @param listener     lifecycle listener, or {@code null}
     * @param initialPhase usually {@link ExecutionPhase#QUEUED} (async) or {@link ExecutionPhase#ADMISSION} (sync)
     */
    public static ExecutionContext start(Deadline deadline, LifecycleListener listener, ExecutionPhase initialPhase) {
        Objects.requireNonNull(deadline, "deadline");
        Objects.requireNonNull(initialPhase, "initialPhase");
        return new ExecutionContext(deadline, listener, initialPhase);
    }

    /**
     * Arms the independent deadline watchdog. When the deadline expires the context is cancelled
     * with {@link CancellationReason#DEADLINE}, which aborts registered transport work.
     */
    public void armWatchdog(DeadlineScheduler scheduler) {
        if (!deadline.isBounded() || completed.get()) {
            return;
        }
        Registration registration = scheduler.schedule(
                () -> cancellation.cancel(CancellationReason.DEADLINE), deadline.remainingNanos());
        this.watchdog = registration;
        if (completed.get()) {
            registration.unregister(); // completed concurrently; do not leave a dangling timer
        }
    }

    public String requestId() {
        return requestId;
    }

    /** Admission priority used by limiters while this request waits for a permit. */
    public RequestPriority priority() {
        return priority;
    }

    public void priority(RequestPriority priority) {
        this.priority = Objects.requireNonNull(priority, "priority");
    }

    public Deadline deadline() {
        return deadline;
    }

    public Cancellation cancellation() {
        return cancellation;
    }

    public MonotonicClock clock() {
        return clock;
    }

    public ExecutionPhase phase() {
        return phase;
    }

    public boolean isCompleted() {
        return completed.get();
    }

    /** Starts a new physical attempt (first send, retry, ...) and returns its 1-based number. */
    public int nextAttempt() {
        return attempts.incrementAndGet();
    }

    /** Physical attempts made so far for this logical request. */
    public int attempts() {
        return attempts.get();
    }

    /** Limits the current attempt's wait for response headers; {@code null} removes the limit. */
    public void attemptDeadline(Deadline deadline) {
        this.attemptDeadline = deadline == null ? null : deadline.earliest(this.deadline);
    }

    /** Deadline for the current wait for response headers: the attempt deadline, never later than the total. */
    public Deadline responseDeadline() {
        Deadline attempt = attemptDeadline;
        return attempt == null ? deadline : attempt;
    }

    /** Whether only the attempt deadline (not the total deadline) has expired. */
    public boolean isAttemptExpired() {
        Deadline attempt = attemptDeadline;
        return attempt != null && attempt.isExpired() && !deadline.isExpired() && !cancellation.isCancelled();
    }

    /** Timeout of the current attempt; the logical request continues. */
    public ReqHelmeTimeoutException attemptTimeout(Throwable cause) {
        Deadline attempt = attemptDeadline;
        return new ReqHelmeTimeoutException(TimeoutKind.ATTEMPT, attempt == null ? null : attempt.budget(), elapsed(),
                requestId, phase, RemoteOutcome.UNKNOWN, cause);
    }

    /** Records the HTTP status once known (used for diagnostics of later failures). */
    public void responseStatus(int status) {
        this.responseStatus = status;
    }

    /** HTTP status if response headers were received, otherwise {@code -1}. */
    public int responseStatus() {
        return responseStatus;
    }

    public long elapsedNanos() {
        return clock.nanoTime() - startNanos;
    }

    public Duration elapsed() {
        return Duration.ofNanos(elapsedNanos());
    }

    /** Moves to the next phase, recording the duration of the previous one. */
    public void enterPhase(ExecutionPhase next) {
        ExecutionPhase previous = this.phase;
        if (previous == next) {
            return;
        }
        long now = clock.nanoTime();
        long duration = now - phaseStartNanos;
        phaseNanos[previous.ordinal()] += duration;
        phaseStartNanos = now;
        this.phase = next;
        if (listener != LifecycleListener.NOOP) {
            emit(LifecycleEvent.Type.PHASE_ENDED, previous, duration, null);
            emit(LifecycleEvent.Type.PHASE_STARTED, next, -1L, null);
        }
    }

    /**
     * Fails fast if the deadline expired or the operation was cancelled. Call before starting any
     * new unit of work (expired work never starts another request).
     */
    public void checkActive() {
        if (deadline.isExpired()) {
            cancellation.cancel(CancellationReason.DEADLINE);
        }
        if (cancellation.isCancelled()) {
            throw failureFor(null);
        }
    }

    /** What is known about the remote effect at the current phase. */
    public RemoteOutcome remoteOutcomeNow() {
        return phase.maySendRequest() ? RemoteOutcome.UNKNOWN : RemoteOutcome.NOT_SENT;
    }

    /**
     * Normalized terminal failure for the current cancellation state.
     *
     * @param cause underlying exception observed by the executing thread, or {@code null}
     */
    public ReqHelmeException failureFor(Throwable cause) {
        CancellationReason reason = cancellation.reason();
        if (reason == null && deadline.isExpired()) {
            cancellation.cancel(CancellationReason.DEADLINE);
            reason = cancellation.reason();
        }
        if (reason == null) {
            throw new IllegalStateException("Context " + requestId + " is not cancelled");
        }
        if (reason == CancellationReason.DEADLINE) {
            return new ReqHelmeTimeoutException(TimeoutKind.TOTAL, deadline.budget(), elapsed(), requestId, phase,
                    remoteOutcomeNow(), cause);
        }
        return new ReqHelmeCancelledException(reason, requestId, phase, remoteOutcomeNow(), cause);
    }

    /**
     * Completes the context exactly once: releases the watchdog and emits the terminal event.
     *
     * @return {@code true} if this call completed the context
     */
    public boolean complete(Throwable failure) {
        if (!completed.compareAndSet(false, true)) {
            return false;
        }
        watchdog.unregister();
        ExecutionPhase last = this.phase;
        long now = clock.nanoTime();
        long duration = now - phaseStartNanos;
        phaseNanos[last.ordinal()] += duration;
        this.phase = ExecutionPhase.COMPLETED;
        if (listener != LifecycleListener.NOOP) {
            emit(LifecycleEvent.Type.PHASE_ENDED, last, duration, null);
            emit(failure == null ? LifecycleEvent.Type.SUCCEEDED : LifecycleEvent.Type.FAILED, last, -1L, failure);
        }
        return true;
    }

    /** Accumulated duration per phase (phases never entered are absent). Snapshot, not live. */
    public Map<ExecutionPhase, Duration> phaseDurations() {
        Map<ExecutionPhase, Duration> result = new EnumMap<>(ExecutionPhase.class);
        for (ExecutionPhase p : PHASES) {
            long nanos = phaseNanos[p.ordinal()];
            if (nanos > 0) {
                result.put(p, Duration.ofNanos(nanos));
            }
        }
        return Collections.unmodifiableMap(result);
    }

    private void emit(LifecycleEvent.Type type, ExecutionPhase eventPhase, long phaseDuration, Throwable failure) {
        if (listener == LifecycleListener.NOOP) {
            return;
        }
        try {
            listener.onEvent(new LifecycleEvent(requestId, type, eventPhase, clock.nanoTime() - startNanos,
                    phaseDuration, failure));
        } catch (RuntimeException ignored) {
            // observability must never break business execution
        }
    }

    @Override
    public String toString() {
        return "ExecutionContext[" + requestId + ", phase=" + phase + ", " + deadline + "]";
    }
}

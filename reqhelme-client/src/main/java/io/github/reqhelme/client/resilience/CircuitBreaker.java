package io.github.reqhelme.client.resilience;

import io.github.reqhelme.core.MonotonicClock;

import java.util.Arrays;
import java.util.Objects;

/**
 * Count-based circuit breaker (CLOSED, OPEN, HALF_OPEN). Every successful {@link #tryAcquire()}
 * must be followed by exactly one of {@link #onSuccess}, {@link #onFailure} or {@link #onIgnored}.
 * State changes happen under one lock, so concurrent results are counted exactly once and only
 * {@code halfOpenCalls} trial calls run at a time.
 */
public final class CircuitBreaker {

    /** Breaker state. */
    public enum State {
        CLOSED, OPEN, HALF_OPEN
    }

    private final String name;
    private final CircuitBreakerPolicy policy;
    private final MonotonicClock clock;
    private final boolean[] failed;
    private final boolean[] slow;

    private State state = State.CLOSED;
    private int next;
    private int recorded;
    private int failures;
    private int slowCalls;
    private long openedAt;
    private int trialPermits;
    private int trialResults;
    private int trialFailures;

    public CircuitBreaker(String name, CircuitBreakerPolicy policy, MonotonicClock clock) {
        this.name = Objects.requireNonNull(name, "name");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.failed = new boolean[policy.windowSize()];
        this.slow = new boolean[policy.windowSize()];
    }

    public String name() {
        return name;
    }

    public synchronized State state() {
        if (state == State.OPEN && openElapsed()) {
            return State.HALF_OPEN;
        }
        return state;
    }

    /** Whether a call may proceed now. */
    public synchronized boolean tryAcquire() {
        if (state == State.OPEN) {
            if (!openElapsed()) {
                return false;
            }
            state = State.HALF_OPEN;
            trialPermits = 0;
            trialResults = 0;
            trialFailures = 0;
        }
        if (state == State.HALF_OPEN) {
            if (trialPermits >= policy.halfOpenCalls()) {
                return false;
            }
            trialPermits++;
        }
        return true;
    }

    public void onSuccess(long durationNanos) {
        record(false, isSlow(durationNanos));
    }

    public void onFailure(long durationNanos) {
        record(true, isSlow(durationNanos));
    }

    /** The call ended without telling anything about downstream health (e.g. caller cancelled). */
    public synchronized void onIgnored() {
        if (state == State.HALF_OPEN && trialPermits > trialResults) {
            trialPermits--;
        }
    }

    private boolean isSlow(long durationNanos) {
        return policy.slowCallDuration() != null && durationNanos > policy.slowCallDuration().toNanos();
    }

    private synchronized void record(boolean failure, boolean slowCall) {
        switch (state) {
            case HALF_OPEN -> {
                trialResults++;
                if (failure || slowCall) {
                    trialFailures++;
                }
                if (trialFailures * 100 >= policy.failureRateThreshold() * policy.halfOpenCalls()) {
                    open();
                } else if (trialResults >= policy.halfOpenCalls()) {
                    close();
                }
            }
            case CLOSED -> {
                if (recorded == failed.length) {
                    failures -= failed[next] ? 1 : 0;
                    slowCalls -= slow[next] ? 1 : 0;
                } else {
                    recorded++;
                }
                failed[next] = failure;
                slow[next] = slowCall;
                failures += failure ? 1 : 0;
                slowCalls += slowCall ? 1 : 0;
                next = (next + 1) % failed.length;
                if (recorded >= policy.minimumCalls()
                        && (failures * 100 >= policy.failureRateThreshold() * recorded
                        || (policy.slowCallDuration() != null
                        && slowCalls * 100 >= policy.slowCallRateThreshold() * recorded))) {
                    open();
                }
            }
            case OPEN -> {
                // a late result from before the breaker opened; nothing to update
            }
        }
    }

    private void open() {
        state = State.OPEN;
        openedAt = clock.nanoTime();
    }

    private void close() {
        state = State.CLOSED;
        next = 0;
        recorded = 0;
        failures = 0;
        slowCalls = 0;
        Arrays.fill(failed, false);
        Arrays.fill(slow, false);
    }

    private boolean openElapsed() {
        return clock.nanoTime() - openedAt >= policy.openDuration().toNanos();
    }

    @Override
    public synchronized String toString() {
        return "CircuitBreaker[" + name + ", " + state() + ", " + recorded + " calls, " + failures + " failures]";
    }
}

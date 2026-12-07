package io.github.reqhelme.client.orchestration;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;

/**
 * Outcome of a {@link Parallel} run: per-step values, failures and timings. Immutable.
 *
 * <p>{@link #elapsed()} is the group's wall time, which is usually far less than the sum of the
 * step durations because the steps overlap.
 */
public final class ParallelResult {

    /** What happened to one step. */
    public enum StepStatus {
        SUCCEEDED,
        FAILED,
        /** Started, then stopped because the group failed fast, timed out or was cancelled. */
        CANCELLED,
        /** Never started because the group had already stopped. */
        NOT_STARTED
    }

    /** One step's outcome; {@code value} is only meaningful when it succeeded. */
    public record StepOutcome(String name, boolean required, StepStatus status, Object value, RuntimeException failure,
                              Duration elapsed) {
    }

    private final Map<String, StepOutcome> outcomes;
    private final Duration elapsed;

    ParallelResult(Map<String, StepOutcome> outcomes, Duration elapsed) {
        this.outcomes = Collections.unmodifiableMap(new LinkedHashMap<>(outcomes));
        this.elapsed = elapsed;
    }

    /**
     * The step's value.
     *
     * @throws NoSuchElementException if the step did not succeed (its failure is the cause)
     */
    public <T> T get(Step<T> step) {
        StepOutcome outcome = outcome(step);
        if (outcome.status() != StepStatus.SUCCEEDED) {
            NoSuchElementException e = new NoSuchElementException("Step '" + step.name() + "' " + outcome.status());
            if (outcome.failure() != null) {
                e.initCause(outcome.failure());
            }
            throw e;
        }
        return cast(outcome.value());
    }

    /** The step's value, or empty if it did not succeed or returned {@code null}. */
    public <T> Optional<T> find(Step<T> step) {
        StepOutcome outcome = outcome(step);
        return outcome.status() == StepStatus.SUCCEEDED ? Optional.ofNullable(cast(outcome.value())) : Optional.empty();
    }

    public StepStatus status(Step<?> step) {
        return outcome(step).status();
    }

    public Optional<RuntimeException> failure(Step<?> step) {
        return Optional.ofNullable(outcome(step).failure());
    }

    /** Every step's outcome in the order the steps were given. */
    public Map<String, StepOutcome> outcomes() {
        return outcomes;
    }

    /** {@code true} when every step, required or optional, succeeded. */
    public boolean allSucceeded() {
        return outcomes.values().stream().allMatch(o -> o.status() == StepStatus.SUCCEEDED);
    }

    /** Wall time of the whole group. */
    public Duration elapsed() {
        return elapsed;
    }

    private StepOutcome outcome(Step<?> step) {
        StepOutcome outcome = outcomes.get(step.name());
        if (outcome == null) {
            throw new IllegalArgumentException("Step '" + step.name() + "' was not part of this run");
        }
        return outcome;
    }

    @SuppressWarnings("unchecked")
    private static <T> T cast(Object value) {
        return (T) value;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("ParallelResult[").append(elapsed.toMillis()).append(" ms");
        outcomes.values().forEach(o -> sb.append(", ").append(o.name()).append('=').append(o.status()));
        return sb.append(']').toString();
    }
}

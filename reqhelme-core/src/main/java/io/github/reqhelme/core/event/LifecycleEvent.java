package io.github.reqhelme.core.event;

import io.github.reqhelme.core.ExecutionPhase;

/**
 * Immutable lifecycle event. Timings are monotonic nanoseconds relative to the start of the
 * logical operation; they are never derived from the wall clock.
 *
 * @param requestId    diagnostic id of the logical request
 * @param type         event type
 * @param phase        phase the event refers to
 * @param elapsedNanos time since the logical operation started
 * @param phaseNanos   duration of the phase for {@code PHASE_ENDED}; {@code -1} otherwise
 * @param failure      terminal failure for {@code FAILED}; {@code null} otherwise
 */
public record LifecycleEvent(String requestId, Type type, ExecutionPhase phase, long elapsedNanos, long phaseNanos,
                             Throwable failure) {

    /** Event types. */
    public enum Type {
        PHASE_STARTED, PHASE_ENDED, SUCCEEDED, FAILED
    }
}

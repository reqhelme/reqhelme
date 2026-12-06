package io.github.reqhelme.core.exception;

import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.RemoteOutcome;

import java.time.Duration;

/**
 * A limit expired. {@link #getRemoteOutcome()} is {@link RemoteOutcome#NOT_SENT} only when the
 * request provably never reached the transport; otherwise it is {@link RemoteOutcome#UNKNOWN}.
 */
public class ReqHelmeTimeoutException extends ReqHelmeException {

    private final TimeoutKind kind;
    private final Duration limit;
    private final Duration elapsed;

    public ReqHelmeTimeoutException(TimeoutKind kind, Duration limit, Duration elapsed, String requestId,
                                    ExecutionPhase phase, RemoteOutcome remoteOutcome, Throwable cause) {
        super(buildMessage(kind, limit, elapsed, phase, remoteOutcome), cause, requestId, phase, remoteOutcome);
        this.kind = kind;
        this.limit = limit;
        this.elapsed = elapsed;
    }

    private static String buildMessage(TimeoutKind kind, Duration limit, Duration elapsed, ExecutionPhase phase,
                                       RemoteOutcome outcome) {
        StringBuilder sb = new StringBuilder(96).append(kind).append(" timeout");
        if (limit != null) {
            sb.append(" (limit ").append(limit.toMillis()).append(" ms");
            if (elapsed != null) {
                sb.append(", elapsed ").append(elapsed.toMillis()).append(" ms");
            }
            sb.append(')');
        }
        if (phase != null) {
            sb.append(" in phase ").append(phase);
        }
        return sb.append("; remote outcome ").append(outcome).toString();
    }

    public TimeoutKind getKind() {
        return kind;
    }

    /** The limit that expired, or {@code null} if unknown. */
    public Duration getLimit() {
        return limit;
    }

    /** Elapsed time of the logical operation when the timeout was detected, or {@code null}. */
    public Duration getElapsed() {
        return elapsed;
    }
}

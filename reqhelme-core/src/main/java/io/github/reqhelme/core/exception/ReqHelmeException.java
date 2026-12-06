package io.github.reqhelme.core.exception;

import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.RemoteOutcome;

/**
 * Root of the normalized ReqHelme exception hierarchy. Unchecked.
 *
 * <p>Carries the diagnostic request id, the last known execution phase and what is known about
 * the remote effect. Messages must never contain secrets, tokens or full payloads.
 */
public class ReqHelmeException extends RuntimeException {

    private final String requestId;
    private final ExecutionPhase phase;
    private final RemoteOutcome remoteOutcome;

    public ReqHelmeException(String message) {
        this(message, null, null, null, RemoteOutcome.UNKNOWN);
    }

    public ReqHelmeException(String message, Throwable cause) {
        this(message, cause, null, null, RemoteOutcome.UNKNOWN);
    }

    public ReqHelmeException(String message, Throwable cause, String requestId, ExecutionPhase phase,
                             RemoteOutcome remoteOutcome) {
        super(message, cause);
        this.requestId = requestId;
        this.phase = phase;
        this.remoteOutcome = remoteOutcome == null ? RemoteOutcome.UNKNOWN : remoteOutcome;
    }

    /** Diagnostic id of the logical request, or {@code null} if raised outside an execution. */
    public String getRequestId() {
        return requestId;
    }

    /** Last known phase when the failure occurred, or {@code null} if unavailable. */
    public ExecutionPhase getPhase() {
        return phase;
    }

    /** What is known about the remote effect of the request. */
    public RemoteOutcome getRemoteOutcome() {
        return remoteOutcome;
    }
}

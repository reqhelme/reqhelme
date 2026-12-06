package io.github.reqhelme.core.exception;

import io.github.reqhelme.core.CancellationReason;
import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.RemoteOutcome;

/**
 * The operation was cancelled (by the caller, interruption, shutdown or a parent). Cancellation
 * is not a remote rollback; see {@link #getRemoteOutcome()}.
 */
public class ReqHelmeCancelledException extends ReqHelmeException {

    private final CancellationReason reason;

    public ReqHelmeCancelledException(CancellationReason reason, String requestId, ExecutionPhase phase,
                                      RemoteOutcome remoteOutcome, Throwable cause) {
        super("Request cancelled (" + reason + ") in phase " + phase + "; remote outcome " + remoteOutcome,
                cause, requestId, phase, remoteOutcome);
        this.reason = reason;
    }

    public CancellationReason getReason() {
        return reason;
    }
}

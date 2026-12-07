package io.github.reqhelme.client.remote;

import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ReqHelmeException;

/**
 * Reconciliation could not establish whether an operation took effect. The cause is the original
 * failure; do not resubmit a non-idempotent request without further checks.
 */
public class UnknownOutcomeException extends ReqHelmeException {

    public UnknownOutcomeException(String message, Throwable cause, String requestId) {
        super(message, cause, requestId, ExecutionPhase.AWAIT_RESPONSE, RemoteOutcome.UNKNOWN);
    }
}

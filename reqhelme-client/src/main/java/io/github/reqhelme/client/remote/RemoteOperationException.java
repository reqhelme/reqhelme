package io.github.reqhelme.client.remote;

import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ReqHelmeException;

/**
 * A remote operation did not succeed: the server reported failure ({@link RemoteOutcome#FAILED}),
 * or polling stopped while the operation was still pending or its state could not be read
 * ({@link RemoteOutcome#PENDING} / {@link RemoteOutcome#UNKNOWN}). Stopping to poll never cancels
 * the remote work.
 */
public class RemoteOperationException extends ReqHelmeException {

    private final transient RemoteResponse<?> lastResponse;

    public RemoteOperationException(String message, Throwable cause, String operationId, RemoteOutcome outcome,
                                    RemoteResponse<?> lastResponse) {
        super(message, cause, operationId, ExecutionPhase.AWAIT_RESPONSE, outcome);
        this.lastResponse = lastResponse;
    }

    /** The last response received, or {@code null} if none was. */
    public RemoteResponse<?> getLastResponse() {
        return lastResponse;
    }
}

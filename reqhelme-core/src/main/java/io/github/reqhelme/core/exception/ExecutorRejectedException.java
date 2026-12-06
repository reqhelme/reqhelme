package io.github.reqhelme.core.exception;

import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.RemoteOutcome;

/** The executor refused to run the work (saturated or shut down). The request was not sent. */
public class ExecutorRejectedException extends ReqHelmeException {

    public ExecutorRejectedException(String requestId, Throwable cause) {
        super("Executor rejected the request", cause, requestId, ExecutionPhase.QUEUED, RemoteOutcome.NOT_SENT);
    }
}

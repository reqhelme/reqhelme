package io.github.reqhelme.client.resilience;

import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ReqHelmeException;

/** The circuit breaker is open; the request was not sent. Not retried. */
public class CircuitBreakerOpenException extends ReqHelmeException {

    private final String breakerName;

    public CircuitBreakerOpenException(String breakerName, String requestId) {
        super("Circuit breaker '" + breakerName + "' is open", null, requestId, ExecutionPhase.AWAIT_RESPONSE,
                RemoteOutcome.NOT_SENT);
        this.breakerName = breakerName;
    }

    public String getBreakerName() {
        return breakerName;
    }
}

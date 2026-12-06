package io.github.reqhelme.test;

import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ReqHelmeException;

/** No stub matched the request. Mocks fail closed: the request never reaches a real network. */
public class MockMismatchException extends ReqHelmeException {

    public MockMismatchException(String message, String requestId) {
        super(message, null, requestId, ExecutionPhase.AWAIT_RESPONSE, RemoteOutcome.NOT_SENT);
    }
}

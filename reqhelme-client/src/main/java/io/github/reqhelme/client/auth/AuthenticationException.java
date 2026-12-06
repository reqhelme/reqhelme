package io.github.reqhelme.client.auth;

import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ReqHelmeException;

/** Credentials could not be obtained; the request was not sent. Messages never contain secrets. */
public class AuthenticationException extends ReqHelmeException {

    public AuthenticationException(String message, Throwable cause, String requestId) {
        super(message, cause, requestId, ExecutionPhase.AWAIT_RESPONSE, RemoteOutcome.NOT_SENT);
    }
}

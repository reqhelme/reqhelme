package io.github.reqhelme.client.auth;

import io.github.reqhelme.client.error.HttpStatusException;
import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ReqHelmeException;

import java.util.OptionalInt;

/** Credentials could not be obtained; the request was not sent. Messages never contain secrets. */
public class AuthenticationException extends ReqHelmeException {

    public AuthenticationException(String message, Throwable cause, String requestId) {
        super(message, cause, requestId, ExecutionPhase.AWAIT_RESPONSE, RemoteOutcome.NOT_SENT);
    }

    /**
     * The HTTP status the token endpoint answered with, if the failure was an error response
     * (for example 400 for invalid client credentials or 429 when rate limited).
     */
    public OptionalInt getTokenEndpointStatus() {
        for (Throwable cause = getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof TokenEndpointException endpoint) {
                return OptionalInt.of(endpoint.getStatus());
            }
            if (cause instanceof HttpStatusException status) {
                return OptionalInt.of(status.getStatus().value());
            }
        }
        return OptionalInt.empty();
    }
}

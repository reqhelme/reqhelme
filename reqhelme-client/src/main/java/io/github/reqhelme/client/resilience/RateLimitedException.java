package io.github.reqhelme.client.resilience;

import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ReqHelmeException;

/** No rate-limit permit was available within the remaining deadline; the request was not sent. */
public class RateLimitedException extends ReqHelmeException {

    public RateLimitedException(String requestId) {
        super("Client-side rate limit reached", null, requestId, ExecutionPhase.AWAIT_RESPONSE, RemoteOutcome.NOT_SENT);
    }
}

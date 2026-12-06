package io.github.reqhelme.client.error;

import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ReqHelmeException;

/** The response body exceeded the configured maximum size; reading stopped and the connection was released. */
public class ResponseTooLargeException extends ReqHelmeException {

    private final long limit;

    public ResponseTooLargeException(long limit, String requestId) {
        super("Response body exceeds the limit of " + limit + " bytes", null, requestId, ExecutionPhase.READ_BODY,
                RemoteOutcome.UNKNOWN);
        this.limit = limit;
    }

    public long getLimit() {
        return limit;
    }
}

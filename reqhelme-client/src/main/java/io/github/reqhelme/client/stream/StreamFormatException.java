package io.github.reqhelme.client.stream;

import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ReqHelmeException;

/** The stream's content was not acceptable: wrong content type, oversized event or undecodable line. */
public class StreamFormatException extends ReqHelmeException {

    public StreamFormatException(String message, Throwable cause, String requestId) {
        super(message, cause, requestId, ExecutionPhase.READ_BODY, RemoteOutcome.SUCCESS);
    }
}

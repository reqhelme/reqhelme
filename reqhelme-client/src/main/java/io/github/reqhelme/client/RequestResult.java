package io.github.reqhelme.client;

import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpStatus;
import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ReqHelmeException;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

/**
 * Rich outcome of a request that does not throw for request failures. Use it when the caller
 * needs status, timing and the original failure together; plain {@code body()} remains the
 * simple path.
 *
 * @param body          converted body, or {@code null} on failure or empty body
 * @param status        HTTP status, or {@code null} if no response was received
 * @param headers       response headers (empty if no response)
 * @param failure       the (mapped) failure, or {@code null} on success
 * @param remoteOutcome what is known about the remote effect
 * @param requestId     diagnostic id
 * @param elapsed       total elapsed time
 * @param phases        time spent per phase
 */
public record RequestResult<T>(T body, HttpStatus status, HttpHeaders headers, RuntimeException failure,
                               RemoteOutcome remoteOutcome, String requestId, Duration elapsed,
                               Map<ExecutionPhase, Duration> phases) {

    public boolean isSuccess() {
        return failure == null;
    }

    public Optional<T> bodyIfPresent() {
        return Optional.ofNullable(body);
    }

    /** The body, or the failure rethrown. */
    public T orElseThrow() {
        if (failure != null) {
            throw failure;
        }
        return body;
    }

    static RemoteOutcome outcomeOf(RuntimeException failure, HttpStatus status) {
        if (failure instanceof ReqHelmeException reqHelme) {
            return reqHelme.getRemoteOutcome();
        }
        if (failure != null) {
            return RemoteOutcome.UNKNOWN;
        }
        if (status != null && status.value() == 202) {
            return RemoteOutcome.ACCEPTED;
        }
        return RemoteOutcome.SUCCESS;
    }

    /** Builds a result; used by the client implementation. */
    public static <T> RequestResult<T> of(T body, HttpStatus status, HttpHeaders headers, RuntimeException failure,
                                          String requestId, Duration elapsed, Map<ExecutionPhase, Duration> phases) {
        return new RequestResult<>(body, status, headers == null ? HttpHeaders.empty() : headers.readOnly(), failure,
                outcomeOf(failure, status), requestId, elapsed, phases);
    }
}

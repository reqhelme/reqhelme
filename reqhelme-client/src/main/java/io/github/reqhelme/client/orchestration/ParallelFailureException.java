package io.github.reqhelme.client.orchestration;

import io.github.reqhelme.core.exception.ReqHelmeException;

/**
 * A required step of a {@link Parallel} group failed, or the group timed out or was cancelled
 * before every required step succeeded. The cause is the failure that stopped the group; other
 * failures are suppressed. {@link #getResult()} keeps the partial results.
 */
public class ParallelFailureException extends ReqHelmeException {

    private final transient ParallelResult result;

    public ParallelFailureException(String message, Throwable cause, ParallelResult result) {
        super(message, cause);
        this.result = result;
    }

    /** Partial results: successful steps keep their values. */
    public ParallelResult getResult() {
        return result;
    }
}

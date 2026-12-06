package io.github.reqhelme.core;

/**
 * Coarse execution phases of a logical request. Ordering matters: phases before
 * {@link #AWAIT_RESPONSE} guarantee the request was not handed to the network.
 *
 * <p>Finer transport phases (DNS, connect, TLS, pool acquisition) are reported only by transports
 * able to measure them; otherwise they are reported as unavailable rather than invented.
 */
public enum ExecutionPhase {
    /** Waiting for an executor/worker (async) — counts against the deadline. */
    QUEUED,
    /** Waiting for a concurrency permit. */
    ADMISSION,
    /** Resolving URI, headers, cookies, initializers. */
    PREPARE,
    /** Serializing the request body. */
    SERIALIZE,
    /** Interceptors + transport: connect, send, wait for response headers. */
    AWAIT_RESPONSE,
    /** Reading and converting the response body (includes status handlers). */
    READ_BODY,
    /** Terminal: completed (success or failure). */
    COMPLETED;

    /** Whether the request may have reached the remote side when this phase is current. */
    public boolean maySendRequest() {
        return compareTo(AWAIT_RESPONSE) >= 0;
    }
}

package io.github.reqhelme.core.exception;

/** Which limit expired. */
public enum TimeoutKind {
    /** The hard total deadline of the logical operation. */
    TOTAL,
    /** Establishing the transport connection (TCP and, where not separable, TLS). */
    CONNECT,
    /** No bytes received for longer than the read-inactivity limit. */
    READ_INACTIVITY,
    /** Waiting for a concurrency/admission permit. */
    ADMISSION_QUEUE,
    /** Waiting for an executor to start the work. */
    EXECUTOR_QUEUE,
    /** One attempt waited too long for response headers; the logical request may still be retried. */
    ATTEMPT,
    /** A stream delivered no first event or line in time. */
    STREAM_FIRST_EVENT,
    /** A stream went quiet between events or lines for too long. */
    STREAM_IDLE
}

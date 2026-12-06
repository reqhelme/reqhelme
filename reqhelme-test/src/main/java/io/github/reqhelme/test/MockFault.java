package io.github.reqhelme.test;

/** Simulated transport failures. They are artificial and are reported as such in messages. */
public enum MockFault {
    /** Connection refused before anything was sent. */
    CONNECTION_REFUSED,
    /** The connection broke after the request may have been sent. */
    CONNECTION_RESET,
    /** The server never answers; only the deadline or cancellation ends the wait. */
    NO_RESPONSE
}

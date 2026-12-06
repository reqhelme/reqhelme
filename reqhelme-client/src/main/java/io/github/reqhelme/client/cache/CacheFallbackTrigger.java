package io.github.reqhelme.client.cache;

/** Failures that may be answered with a previous response by {@code cacheFallback}. Default: {@link #TIMEOUT}. */
public enum CacheFallbackTrigger {
    /** Any timeout, including the total deadline. */
    TIMEOUT,
    /** DNS or connect failures (the request was not sent). */
    CONNECTION_FAILURE,
    /** 502, 503 or 504 responses. */
    GATEWAY_ERROR,
    /** The circuit breaker rejected the request. */
    CIRCUIT_OPEN
}

package io.github.reqhelme.client.observe;

/**
 * Receives a summary of every completed request (metrics, logging, custom sinks). Called on the
 * thread that finished the request; implementations must be fast and must not throw. Exceptions
 * are caught and ignored, so observability can never break a request.
 */
@FunctionalInterface
public interface RequestObserver {

    void onComplete(RequestSummary summary);

    /** Whether summaries for this observer should include redacted headers. */
    default boolean wantsHeaders() {
        return false;
    }
}

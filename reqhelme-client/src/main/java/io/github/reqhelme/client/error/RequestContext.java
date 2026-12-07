package io.github.reqhelme.client.error;

import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.core.ExecutionPhase;

import java.net.URI;
import java.time.Duration;
import java.util.Map;

/** Read-only view of a request, passed to exception mappers. Contains no credentials or bodies. */
public interface RequestContext {

    String requestId();

    /** Name of the client, or {@code null} for unnamed clients. */
    String clientName();

    HttpMethod method();

    /** Target URI, or {@code null} if the failure happened before it was resolved. */
    URI uri();

    /** The URI template passed to {@code uri(String, ...)}, or {@code null}. */
    String uriTemplate();

    /** Normalized target host, or {@code null}. */
    String host();

    ExecutionPhase phase();

    Duration elapsed();

    Duration remaining();

    /** HTTP status if response headers were received, otherwise {@code -1}. */
    int responseStatus();

    Map<String, Object> attributes();

    /**
     * Network attempts made for this request, retries and hedged copies included; {@code 0} if
     * nothing was sent. More than one attempt on a failure means retries were exhausted.
     */
    default int attempts() {
        return 0;
    }
}

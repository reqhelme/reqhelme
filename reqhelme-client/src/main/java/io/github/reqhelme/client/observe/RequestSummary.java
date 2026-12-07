package io.github.reqhelme.client.observe;

import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.RemoteOutcome;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/**
 * What happened to one logical request, handed to {@link RequestObserver}s after completion.
 * Built only when at least one observer is registered.
 *
 * <p>Contains no bodies and no query strings. Headers are present only when the observer asked
 * for them, and are already redacted.
 *
 * @param requestId       diagnostic id
 * @param clientName      client name, or {@code null}
 * @param resourceGroup   resource group, or {@code null}
 * @param method          HTTP method
 * @param uri             scheme, host, port and path; never the query string or user info
 * @param uriTemplate     URI template if the request used one; low-cardinality metric tag
 * @param status          HTTP status, or {@code -1} if no response was received
 * @param outcome         caller-side outcome
 * @param remoteOutcome   what is known about the remote effect
 * @param failure         failure type and message, or {@code null}
 * @param startedAt       wall-clock start (display only; durations are monotonic)
 * @param elapsed         total elapsed time
 * @param phases          measured phase durations; phases that did not run are absent
 * @param attempts        physical attempts (1 without retries; 0 if nothing was sent)
 * @param source          where the result came from
 * @param requestHeaders  redacted request headers, or {@code null} unless requested
 * @param responseHeaders redacted response headers, or {@code null} unless requested
 */
public record RequestSummary(String requestId, String clientName, String resourceGroup, HttpMethod method, String uri,
                             String uriTemplate, int status, Outcome outcome, RemoteOutcome remoteOutcome,
                             Failure failure, Instant startedAt, Duration elapsed,
                             Map<ExecutionPhase, Duration> phases, int attempts, Source source, HttpHeaders requestHeaders,
                             HttpHeaders responseHeaders) {

    /** Caller-side outcome. */
    public enum Outcome {
        SUCCESS, HTTP_ERROR, TIMEOUT, CANCELLED, REJECTED, FAILED,
        /** The request failed and a previous response was returned instead (see {@code failure}). */
        RECOVERED
    }

    /** Origin of the returned response. */
    public enum Source {
        NETWORK, CACHE, CACHE_FALLBACK,
        /** A stored response the server confirmed unchanged with {@code 304 Not Modified}. */
        REVALIDATED
    }

    /** Failure description; the message is already sanitized. */
    public record Failure(String type, String message) {
    }

    /** The phase that took longest, or {@code null}. */
    public ExecutionPhase slowestPhase() {
        ExecutionPhase slowest = null;
        Duration max = Duration.ZERO;
        for (Map.Entry<ExecutionPhase, Duration> entry : phases.entrySet()) {
            if (entry.getValue().compareTo(max) > 0) {
                max = entry.getValue();
                slowest = entry.getKey();
            }
        }
        return slowest;
    }
}

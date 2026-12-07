package io.github.reqhelme.test;

import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpMethod;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

/**
 * A request received by {@link MockHttp}, for assertions.
 *
 * @param method     method
 * @param uri        full URI
 * @param headers    read-only headers as sent (after auth and interceptors)
 * @param body       body bytes; empty for streaming bodies, which are not captured
 * @param attempt    attempt number of the logical request (1 first, 2 first retry, ...); 0 when
 *                   unknown, as for requests over {@link MockServer}
 * @param receivedAt when the mock received it
 * @param sequence   position among all requests the mock received since creation or the last
 *                   {@link MockHttp#reset()}, starting at 1
 */
public record RecordedRequest(HttpMethod method, URI uri, HttpHeaders headers, byte[] body, int attempt,
                              Instant receivedAt, long sequence) {

    public RecordedRequest(HttpMethod method, URI uri, HttpHeaders headers, byte[] body) {
        this(method, uri, headers, body, 0, Instant.now(), 0);
    }

    RecordedRequest withSequence(long value) {
        return new RecordedRequest(method, uri, headers, body, attempt, receivedAt, value);
    }

    public String bodyAsString() {
        return new String(body, StandardCharsets.UTF_8);
    }

    public String header(String name) {
        return headers.getFirst(name);
    }
}

package io.github.reqhelme.test;

import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpMethod;

import java.net.URI;
import java.nio.charset.StandardCharsets;

/**
 * A request received by {@link MockHttp}, for assertions.
 *
 * @param method  method
 * @param uri     full URI
 * @param headers read-only headers as sent (after auth and interceptors)
 * @param body    body bytes; empty for streaming bodies, which are not captured
 */
public record RecordedRequest(HttpMethod method, URI uri, HttpHeaders headers, byte[] body) {

    public String bodyAsString() {
        return new String(body, StandardCharsets.UTF_8);
    }

    public String header(String name) {
        return headers.getFirst(name);
    }
}

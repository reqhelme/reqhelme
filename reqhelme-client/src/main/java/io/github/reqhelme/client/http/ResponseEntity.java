package io.github.reqhelme.client.http;

import java.util.Objects;

/**
 * Status, headers and (nullable) converted body of a response.
 *
 * @param status  HTTP status (unknown codes preserved)
 * @param headers read-only response headers
 * @param body    converted body, or {@code null} for empty/bodiless responses
 * @param <T>     body type
 */
public record ResponseEntity<T>(HttpStatus status, HttpHeaders headers, T body) {

    public ResponseEntity {
        Objects.requireNonNull(status, "status");
        headers = headers == null ? HttpHeaders.empty() : headers.readOnly();
    }

    public boolean hasBody() {
        return body != null;
    }
}

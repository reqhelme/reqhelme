package io.github.reqhelme.test;

import io.github.reqhelme.client.http.HttpMethod;

import java.util.List;
import java.util.Objects;

/**
 * Asserts that requests were received in a given order. Each {@link #verify} looks for the next
 * matching request after the one matched before; unrelated requests in between are allowed.
 */
public final class InOrder {

    private final List<RecordedRequest> requests;
    private int position;
    private String previous = "start";

    InOrder(List<RecordedRequest> requests) {
        this.requests = requests;
    }

    /** @throws AssertionError if no matching request follows the previously verified one */
    public InOrder verify(HttpMethod method, String pathTemplate) {
        Objects.requireNonNull(method, "method");
        PathTemplate template = PathTemplate.parse(pathTemplate);
        for (int i = position; i < requests.size(); i++) {
            RecordedRequest request = requests.get(i);
            if (request.method().equals(method) && template.matches(request.uri().getRawPath())) {
                position = i + 1;
                previous = method + " " + pathTemplate;
                return this;
            }
        }
        throw new AssertionError("Expected " + method + " " + pathTemplate + " after " + previous
                + " but it was not received in that order");
    }
}

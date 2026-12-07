package io.github.reqhelme.test;

import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.MediaType;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;

/**
 * A canned response or fault. Immutable; every method returns a new instance.
 *
 * <pre>{@code
 * MockResponse.json(200, "{\"id\":7}")
 * MockResponse.status(503).header("Retry-After", "1")
 * MockResponse.text(200, "slow").delay(Duration.ofSeconds(2))
 * MockResponse.text(200, "x".repeat(100)).trickle(Duration.ofMillis(50))
 * MockResponse.fault(MockFault.CONNECTION_RESET)
 * }</pre>
 */
public final class MockResponse {

    private final int status;
    private final HttpHeaders headers;
    private final byte[] body;
    private final Duration delay;
    private final Duration trickleInterval;
    private final MockFault fault;

    private MockResponse(int status, HttpHeaders headers, byte[] body, Duration delay, Duration trickleInterval,
                         MockFault fault) {
        this.status = status;
        this.headers = headers.readOnly();
        this.body = body;
        this.delay = delay;
        this.trickleInterval = trickleInterval;
        this.fault = fault;
    }

    public static MockResponse status(int status) {
        return new MockResponse(status, HttpHeaders.empty(), new byte[0], Duration.ZERO, null, null);
    }

    public static MockResponse text(int status, String body) {
        return status(status).body(MediaType.TEXT_PLAIN.withCharset(StandardCharsets.UTF_8),
                body.getBytes(StandardCharsets.UTF_8));
    }

    public static MockResponse json(int status, String json) {
        return status(status).body(MediaType.APPLICATION_JSON, json.getBytes(StandardCharsets.UTF_8));
    }

    public static MockResponse bytes(int status, MediaType contentType, byte[] body) {
        return status(status).body(contentType, body);
    }

    /** A successful OAuth2 token endpoint answer ({@code token_type} Bearer). */
    public static MockResponse oauth2Token(String accessToken, Duration expiresIn) {
        Objects.requireNonNull(accessToken, "accessToken");
        Objects.requireNonNull(expiresIn, "expiresIn");
        return json(200, "{\"access_token\":\"" + accessToken + "\",\"token_type\":\"Bearer\",\"expires_in\":"
                + expiresIn.toSeconds() + "}");
    }

    /** A transport-level failure instead of a response. */
    public static MockResponse fault(MockFault fault) {
        return new MockResponse(0, HttpHeaders.empty(), new byte[0], Duration.ZERO, null,
                Objects.requireNonNull(fault, "fault"));
    }

    public MockResponse header(String name, String value) {
        HttpHeaders copy = headers.copy();
        copy.add(name, value);
        return new MockResponse(status, copy, body, delay, trickleInterval, fault);
    }

    public MockResponse body(MediaType contentType, byte[] content) {
        HttpHeaders copy = headers.copy();
        copy.setContentType(contentType);
        return new MockResponse(status, copy, content.clone(), delay, trickleInterval, fault);
    }

    /** Waits this long before sending headers; bounded by the request deadline and cancellation. */
    public MockResponse delay(Duration value) {
        return new MockResponse(status, headers, body, Objects.requireNonNull(value, "delay"), trickleInterval, fault);
    }

    /** Sends the body one byte per interval, like a slow or stalled downstream. */
    public MockResponse trickle(Duration interval) {
        return new MockResponse(status, headers, body, delay, Objects.requireNonNull(interval, "interval"), fault);
    }

    int status() {
        return status;
    }

    HttpHeaders headers() {
        return headers;
    }

    byte[] body() {
        return body;
    }

    Duration delay() {
        return delay;
    }

    Duration trickleInterval() {
        return trickleInterval;
    }

    MockFault fault() {
        return fault;
    }

    @Override
    public String toString() {
        return fault != null ? "MockResponse[" + fault + "]" : "MockResponse[" + status + ", " + body.length + " bytes]";
    }
}

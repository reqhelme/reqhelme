package io.github.reqhelme.client.error;

import io.github.reqhelme.client.convert.TypeRef;
import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpStatus;
import io.github.reqhelme.client.http.MediaType;
import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ReqHelmeException;

import java.lang.reflect.Type;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * The server answered with a status classified as an error. Carries status, read-only headers and
 * a bounded copy of the error body (at most {@link #MAX_CAPTURED_BODY_BYTES}); the message
 * contains method, redacted URI and status only — never the body.
 */
public class HttpStatusException extends ReqHelmeException {

    /** Upper bound of captured error body bytes. */
    public static final int MAX_CAPTURED_BODY_BYTES = 64 * 1024;

    /** Converts captured error bytes to a type using the client's converters. */
    @FunctionalInterface
    public interface ErrorBodyReader {
        Object read(Type type, MediaType contentType, byte[] body);
    }

    private final HttpStatus status;
    private final HttpHeaders responseHeaders;
    private final byte[] responseBody;
    private final boolean bodyTruncated;
    private final transient ErrorBodyReader bodyReader;

    protected HttpStatusException(HttpStatus status, HttpHeaders headers, byte[] body, boolean truncated,
                                  ClientRequest request, ErrorBodyReader bodyReader) {
        super(status + (request == null ? "" : " from " + request), null,
                request == null ? null : request.requestId(), ExecutionPhase.READ_BODY,
                status.is2xxSuccessful() ? RemoteOutcome.SUCCESS : RemoteOutcome.FAILED);
        this.status = status;
        this.responseHeaders = headers == null ? HttpHeaders.empty() : headers.readOnly();
        this.responseBody = body == null ? new byte[0] : body;
        this.bodyTruncated = truncated;
        this.bodyReader = bodyReader;
    }

    /** Creates the most specific subtype for the status. */
    public static HttpStatusException create(HttpStatus status, HttpHeaders headers, byte[] body, boolean truncated,
                                             ClientRequest request, ErrorBodyReader bodyReader) {
        if (status.is4xxClientError()) {
            return new HttpClientErrorException(status, headers, body, truncated, request, bodyReader);
        }
        if (status.is5xxServerError()) {
            return new HttpServerErrorException(status, headers, body, truncated, request, bodyReader);
        }
        return new UnknownHttpStatusException(status, headers, body, truncated, request, bodyReader);
    }

    public HttpStatus getStatus() {
        return status;
    }

    public HttpHeaders getResponseHeaders() {
        return responseHeaders;
    }

    /** Captured body bytes (copy). */
    public byte[] getResponseBodyAsByteArray() {
        return responseBody.clone();
    }

    /** Whether the captured body was cut at {@link #MAX_CAPTURED_BODY_BYTES}. */
    public boolean isResponseBodyTruncated() {
        return bodyTruncated;
    }

    /** Captured body decoded with the response charset (UTF-8 when absent). */
    public String getResponseBodyAsString() {
        return new String(responseBody, charset());
    }

    /** Converts the captured error body with the client's converters; {@code null} if empty. */
    public <E> E getResponseBodyAs(Class<E> type) {
        return convert(type);
    }

    public <E> E getResponseBodyAs(TypeRef<E> type) {
        return convert(type.getType());
    }

    @SuppressWarnings("unchecked")
    private <E> E convert(Type type) {
        if (responseBody.length == 0) {
            return null;
        }
        if (bodyReader == null) {
            throw new IllegalStateException("No converters available (exception was deserialized or created manually)");
        }
        return (E) bodyReader.read(type, contentType(), responseBody);
    }

    private MediaType contentType() {
        try {
            MediaType contentType = responseHeaders.getContentType();
            return contentType == null ? MediaType.APPLICATION_OCTET_STREAM : contentType;
        } catch (IllegalArgumentException e) {
            return MediaType.APPLICATION_OCTET_STREAM;
        }
    }

    private Charset charset() {
        try {
            Charset charset = contentType().charset();
            return charset == null ? StandardCharsets.UTF_8 : charset;
        } catch (RuntimeException e) {
            return StandardCharsets.UTF_8;
        }
    }
}

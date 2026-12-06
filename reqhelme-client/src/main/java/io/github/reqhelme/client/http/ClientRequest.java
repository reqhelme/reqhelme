package io.github.reqhelme.client.http;

import java.net.URI;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable, fully resolved outgoing request as seen by initializers, interceptors, status
 * handlers and transports. Use {@link #mutate()} to derive a modified copy.
 */
public final class ClientRequest {

    /** Attribute holding the URI template the request was built from, when there was one. */
    public static final String URI_TEMPLATE_ATTRIBUTE = "reqhelme.uriTemplate";

    private final String requestId;
    private final HttpMethod method;
    private final URI uri;
    private final HttpHeaders headers;
    private final Map<String, Object> attributes;
    private final RequestBody body;

    private ClientRequest(Builder builder) {
        this.requestId = builder.requestId;
        this.method = Objects.requireNonNull(builder.method, "method");
        this.uri = Objects.requireNonNull(builder.uri, "uri");
        this.headers = builder.headers.readOnly();
        this.attributes = Collections.unmodifiableMap(new LinkedHashMap<>(builder.attributes));
        this.body = builder.body == null ? RequestBody.empty() : builder.body;
    }

    public static Builder builder(HttpMethod method, URI uri) {
        return new Builder(method, uri);
    }

    /** Diagnostic id of the logical request (may be {@code null} outside an execution). */
    public String requestId() {
        return requestId;
    }

    public HttpMethod method() {
        return method;
    }

    public URI uri() {
        return uri;
    }

    /** Read-only headers. */
    public HttpHeaders headers() {
        return headers;
    }

    /** Read-only request attributes (never sent over the wire). */
    public Map<String, Object> attributes() {
        return attributes;
    }

    public RequestBody body() {
        return body;
    }

    /** A builder pre-populated with this request. */
    public Builder mutate() {
        Builder builder = new Builder(method, uri);
        builder.requestId = requestId;
        builder.headers = headers.copy();
        builder.attributes.putAll(attributes);
        builder.body = body;
        return builder;
    }

    /** Method and URI without query string (query values may contain secrets). */
    @Override
    public String toString() {
        return method + " " + redactedUri(uri);
    }

    /** Scheme, authority and path only; userinfo, query and fragment are removed. */
    public static String redactedUri(URI uri) {
        if (uri.getHost() == null) {
            return uri.getRawPath() == null ? "<opaque>" : uri.getRawPath();
        }
        StringBuilder sb = new StringBuilder();
        if (uri.getScheme() != null) {
            sb.append(uri.getScheme()).append("://");
        }
        sb.append(uri.getHost());
        if (uri.getPort() != -1) {
            sb.append(':').append(uri.getPort());
        }
        if (uri.getRawPath() != null) {
            sb.append(uri.getRawPath());
        }
        if (uri.getRawQuery() != null) {
            sb.append("?<redacted>");
        }
        return sb.toString();
    }

    /** Mutable builder; not thread-safe. */
    public static final class Builder {
        private String requestId;
        private HttpMethod method;
        private URI uri;
        private HttpHeaders headers = new HttpHeaders();
        private final Map<String, Object> attributes = new LinkedHashMap<>();
        private RequestBody body;

        private Builder(HttpMethod method, URI uri) {
            this.method = method;
            this.uri = uri;
        }

        public Builder requestId(String requestId) {
            this.requestId = requestId;
            return this;
        }

        public Builder method(HttpMethod method) {
            this.method = Objects.requireNonNull(method, "method");
            return this;
        }

        public HttpMethod method() {
            return method;
        }

        public Builder uri(URI uri) {
            this.uri = Objects.requireNonNull(uri, "uri");
            return this;
        }

        public URI uri() {
            return uri;
        }

        /** Mutable headers of this builder. */
        public HttpHeaders headers() {
            return headers;
        }

        public Builder headers(HttpHeaders headers) {
            this.headers = headers.copy();
            return this;
        }

        /** Mutable attributes of this builder. */
        public Map<String, Object> attributes() {
            return attributes;
        }

        public Builder body(RequestBody body) {
            this.body = body;
            return this;
        }

        public RequestBody body() {
            return body;
        }

        public ClientRequest build() {
            return new ClientRequest(this);
        }
    }
}

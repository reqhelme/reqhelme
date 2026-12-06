package io.github.reqhelme.client.http;

import java.util.Objects;

/**
 * HTTP request method. Standard methods are constants; arbitrary extension methods are supported
 * via {@link #valueOf(String)} (validated as an RFC 9110 token).
 */
public final class HttpMethod {

    public static final HttpMethod GET = new HttpMethod("GET", true, true);
    public static final HttpMethod HEAD = new HttpMethod("HEAD", true, true);
    public static final HttpMethod POST = new HttpMethod("POST", false, false);
    public static final HttpMethod PUT = new HttpMethod("PUT", false, true);
    public static final HttpMethod PATCH = new HttpMethod("PATCH", false, false);
    public static final HttpMethod DELETE = new HttpMethod("DELETE", false, true);
    public static final HttpMethod OPTIONS = new HttpMethod("OPTIONS", true, true);
    public static final HttpMethod TRACE = new HttpMethod("TRACE", true, true);

    private static final HttpMethod[] STANDARD = {GET, HEAD, POST, PUT, PATCH, DELETE, OPTIONS, TRACE};

    private final String name;
    private final boolean safe;
    private final boolean idempotent;

    private HttpMethod(String name, boolean safe, boolean idempotent) {
        this.name = name;
        this.safe = safe;
        this.idempotent = idempotent;
    }

    /** Returns the standard constant or a new extension method (case-sensitive per RFC 9110). */
    public static HttpMethod valueOf(String method) {
        Objects.requireNonNull(method, "method");
        for (HttpMethod standard : STANDARD) {
            if (standard.name.equals(method)) {
                return standard;
            }
        }
        if (!HttpHeaders.isToken(method)) {
            throw new IllegalArgumentException("Invalid HTTP method: " + method);
        }
        return new HttpMethod(method, false, false);
    }

    public String name() {
        return name;
    }

    /** RFC 9110 safe method (read-only semantics). */
    public boolean isSafe() {
        return safe;
    }

    /** RFC 9110 idempotent method. Business-level replay safety may still differ. */
    public boolean isIdempotent() {
        return idempotent;
    }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof HttpMethod other && name.equals(other.name));
    }

    @Override
    public int hashCode() {
        return name.hashCode();
    }

    @Override
    public String toString() {
        return name;
    }
}

package io.github.reqhelme.client.routing;

import io.github.reqhelme.client.http.UriSchemes;

import java.net.URI;
import java.util.Locale;
import java.util.Objects;

/**
 * One backend of a {@link LoadBalancer}.
 *
 * @param uri      scheme, host, port and optional base path, e.g. {@code https://10.0.0.7:8443/api}
 * @param weight   relative share of traffic within its priority tier (at least 1)
 * @param priority tier; lower tiers are used first and higher tiers only when no lower endpoint is healthy
 */
public record Endpoint(URI uri, int weight, int priority) {

    public Endpoint {
        Objects.requireNonNull(uri, "uri");
        if (!uri.isAbsolute() || uri.getHost() == null || !UriSchemes.isHttp(uri.getScheme())) {
            throw new IllegalArgumentException("Endpoint must be an absolute http(s) URI with a host: " + uri);
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("Endpoint must not contain user info, query or fragment");
        }
        if (weight < 1) {
            throw new IllegalArgumentException("weight must be >= 1");
        }
        if (priority < 0) {
            throw new IllegalArgumentException("priority must be >= 0");
        }
    }

    public static Endpoint of(String uri) {
        return new Endpoint(URI.create(uri), 1, 0);
    }

    public static Endpoint of(String uri, int weight) {
        return new Endpoint(URI.create(uri), weight, 0);
    }

    public static Endpoint of(String uri, int weight, int priority) {
        return new Endpoint(URI.create(uri), weight, priority);
    }

    /** {@code host:port} with the scheme's default port filled in, used to identify the endpoint. */
    public String authority() {
        return uri.getHost().toLowerCase(Locale.ROOT) + ':' + UriSchemes.effectivePort(uri);
    }
}

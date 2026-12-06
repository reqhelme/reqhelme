package io.reqhelme.client;

import io.reqhelme.client.http.HttpHeaders;
import io.reqhelme.client.uri.UriTemplate;

import java.net.URI;
import java.util.Objects;

/**
 * Inserts an API version into a request (equivalent of Spring 7's {@code ApiVersionInserter}).
 * Built-in strategies: request header and query parameter; custom strategies (path segment,
 * media-type parameter) implement this interface.
 */
public interface ApiVersionInserter {

    /** Returns the URI with the version applied (default: unchanged). */
    default URI insertVersion(Object version, URI uri) {
        return uri;
    }

    /** Applies the version to headers (default: no-op). */
    default void insertVersion(Object version, HttpHeaders headers) {
    }

    /** Sends the version in a request header, e.g. {@code API-Version: 1.2}. */
    static ApiVersionInserter header(String headerName) {
        Objects.requireNonNull(headerName, "headerName");
        return new ApiVersionInserter() {
            @Override
            public void insertVersion(Object version, HttpHeaders headers) {
                headers.set(headerName, String.valueOf(version));
            }
        };
    }

    /** Sends the version as a strictly encoded query parameter, e.g. {@code ?version=1.2}. */
    static ApiVersionInserter queryParam(String parameterName) {
        Objects.requireNonNull(parameterName, "parameterName");
        return new ApiVersionInserter() {
            @Override
            public URI insertVersion(Object version, URI uri) {
                String raw = uri.toString();
                String fragment = "";
                int hash = raw.indexOf('#');
                if (hash >= 0) {
                    fragment = raw.substring(hash);
                    raw = raw.substring(0, hash);
                }
                String separator = uri.getRawQuery() == null ? "?" : "&";
                return URI.create(raw + separator + UriTemplate.encodeStrict(parameterName) + '='
                        + UriTemplate.encodeStrict(String.valueOf(version)) + fragment);
            }
        };
    }
}

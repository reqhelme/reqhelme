package io.github.reqhelme.client;

import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.MediaType;
import io.github.reqhelme.client.uri.UriTemplate;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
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

    /**
     * Inserts the version as a path segment at {@code index} (0 = first segment), e.g. index 0 turns
     * {@code /customers/1} into {@code /v2/customers/1}. The value is used as-is, so include any prefix.
     */
    static ApiVersionInserter pathSegment(int index) {
        if (index < 0) {
            throw new IllegalArgumentException("index must be >= 0");
        }
        return new ApiVersionInserter() {
            @Override
            public URI insertVersion(Object version, URI uri) {
                String path = uri.getRawPath() == null ? "" : uri.getRawPath();
                List<String> segments = new ArrayList<>();
                for (String segment : path.split("/")) {
                    if (!segment.isEmpty()) {
                        segments.add(segment);
                    }
                }
                if (index > segments.size()) {
                    throw new IllegalArgumentException("Cannot insert API version at segment " + index + " of " + path);
                }
                segments.add(index, UriTemplate.encodeStrict(String.valueOf(version)));
                StringBuilder rebuilt = new StringBuilder();
                if (uri.getScheme() != null) {
                    rebuilt.append(uri.getScheme()).append(':');
                }
                if (uri.getRawAuthority() != null) {
                    rebuilt.append("//").append(uri.getRawAuthority());
                }
                rebuilt.append('/').append(String.join("/", segments));
                if (path.endsWith("/") && !segments.isEmpty()) {
                    rebuilt.append('/');
                }
                if (uri.getRawQuery() != null) {
                    rebuilt.append('?').append(uri.getRawQuery());
                }
                if (uri.getRawFragment() != null) {
                    rebuilt.append('#').append(uri.getRawFragment());
                }
                return URI.create(rebuilt.toString());
            }
        };
    }

    /**
     * Adds the version as a media type parameter to {@code Accept} and, if present,
     * {@code Content-Type}, e.g. {@code application/json;v=2}.
     */
    static ApiVersionInserter mediaTypeParameter(String parameterName) {
        Objects.requireNonNull(parameterName, "parameterName");
        return new ApiVersionInserter() {
            @Override
            public void insertVersion(Object version, HttpHeaders headers) {
                String value = String.valueOf(version);
                List<MediaType> accept = headers.getAccept();
                if (!accept.isEmpty()) {
                    headers.setAccept(accept.stream().map(m -> m.withParameter(parameterName, value)).toList());
                }
                MediaType contentType = headers.getContentType();
                if (contentType != null) {
                    headers.setContentType(contentType.withParameter(parameterName, value));
                }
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

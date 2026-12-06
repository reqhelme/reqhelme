package io.github.reqhelme.client.uri;

import java.net.URI;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/**
 * Mutable URI builder used by {@code uri(Function<UriBuilder, URI>)} callbacks. Values passed to
 * {@link #queryParam} and {@link #pathSegment} are strictly encoded; strings containing
 * {@code {var}} placeholders are treated as templates and expanded at {@link #build} time.
 */
public interface UriBuilder {

    /** Appends raw template text to the path. */
    UriBuilder path(String path);

    /** Appends path segments, each prefixed by {@code /}; {@code /} inside a segment is encoded. */
    UriBuilder pathSegment(String... segments);

    /** Adds query parameter values (no values = {@code ?name}). */
    UriBuilder queryParam(String name, Object... values);

    UriBuilder queryParam(String name, Collection<?> values);

    /** Adds the parameter only if the optional is present. */
    UriBuilder queryParamIfPresent(String name, Optional<?> value);

    /** Replaces all values of a parameter (no values removes it). */
    UriBuilder replaceQueryParam(String name, Object... values);

    UriBuilder fragment(String fragment);

    /** Expands remaining variables with positional values (defaults apply to their own names). */
    URI build(Object... uriVariables);

    /** Expands remaining variables with named values (then defaults). */
    URI build(Map<String, ?> uriVariables);
}

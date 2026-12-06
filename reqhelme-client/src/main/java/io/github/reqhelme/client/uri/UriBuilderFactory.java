package io.github.reqhelme.client.uri;

import java.net.URI;
import java.util.Map;

/** Creates URIs from templates, applying a base URL and default variables. Implementations are immutable. */
public interface UriBuilderFactory {

    /** A builder initialized from a template (relative templates are resolved against the base URL). */
    UriBuilder uriString(String uriTemplate);

    /** A builder initialized from the base URL (or empty). */
    UriBuilder builder();

    URI expand(String uriTemplate, Object... uriVariables);

    URI expand(String uriTemplate, Map<String, ?> uriVariables);

    /** Resolves a ready-made {@link URI}: relative URIs are combined with the base URL, absolute ones are used as-is. */
    URI resolve(URI uri);
}

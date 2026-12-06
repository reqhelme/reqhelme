package io.github.reqhelme.client;

import io.github.reqhelme.client.http.HttpMethod;

import java.net.URI;
import java.util.Map;

/**
 * Chooses a resource group for requests that did not name one, e.g. from a tenant attribute.
 * Runs on the calling thread before submission; must be fast and must return a configured group
 * name or {@code null} for the client default. Unknown names fail the request.
 */
@FunctionalInterface
public interface ResourceGroupResolver {

    String resolve(HttpMethod method, URI uri, Map<String, Object> attributes);
}

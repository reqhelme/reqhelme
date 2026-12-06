package io.github.reqhelme.client.interceptor;

import io.github.reqhelme.client.http.ClientRequest;

/**
 * Initializes a request before interceptors run (equivalent of Spring's
 * {@code ClientHttpRequestInitializer}), e.g. to add headers. Runs once per logical request.
 */
@FunctionalInterface
public interface ClientRequestInitializer {

    void initialize(ClientRequest.Builder request);
}

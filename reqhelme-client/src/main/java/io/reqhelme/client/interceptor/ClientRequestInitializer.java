package io.reqhelme.client.interceptor;

import io.reqhelme.client.http.ClientRequest;

/**
 * Initializes a request before interceptors run (equivalent of Spring's
 * {@code ClientHttpRequestInitializer}), e.g. to add headers. Runs once per logical request.
 */
@FunctionalInterface
public interface ClientRequestInitializer {

    void initialize(ClientRequest.Builder request);
}

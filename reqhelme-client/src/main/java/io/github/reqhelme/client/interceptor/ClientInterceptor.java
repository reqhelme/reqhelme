package io.github.reqhelme.client.interceptor;

import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.client.http.ClientResponse;

import java.io.IOException;

/**
 * Intercepts the exchange (equivalent of Spring's {@code ClientHttpRequestInterceptor}). Runs inside
 * the request deadline: time spent here counts against the budget. An interceptor may call
 * {@link Chain#proceed} more than once only for repeatable bodies; non-repeatable bodies are
 * rejected on a second send.
 */
@FunctionalInterface
public interface ClientInterceptor {

    ClientResponse intercept(ClientRequest request, Chain chain) throws IOException;

    /** Continues with the next interceptor or the transport. */
    @FunctionalInterface
    interface Chain {
        ClientResponse proceed(ClientRequest request) throws IOException;
    }
}

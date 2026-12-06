package io.github.reqhelme.client.error;

import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.client.http.ClientResponse;

import java.io.IOException;

/**
 * Handles a response whose status matched a predicate (equivalent of RestClient's
 * {@code ResponseSpec.ErrorHandler}). Throwing signals failure; returning normally means the
 * response is accepted and body extraction continues (e.g. accepting 404 on DELETE).
 */
@FunctionalInterface
public interface ResponseErrorHandler {

    /** Accepts the response without error. */
    ResponseErrorHandler ACCEPT = (request, response) -> { };

    void handle(ClientRequest request, ClientResponse response) throws IOException;
}

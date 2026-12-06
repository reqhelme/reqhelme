package io.reqhelme.client.error;

import io.reqhelme.client.http.ClientRequest;
import io.reqhelme.client.http.HttpHeaders;
import io.reqhelme.client.http.HttpStatus;

/** Status outside the 4xx/5xx series that was classified as an error (e.g. an unknown 6xx code). */
public class UnknownHttpStatusException extends HttpStatusException {

    public UnknownHttpStatusException(HttpStatus status, HttpHeaders headers, byte[] body, boolean truncated,
                                      ClientRequest request, ErrorBodyReader bodyReader) {
        super(status, headers, body, truncated, request, bodyReader);
    }
}

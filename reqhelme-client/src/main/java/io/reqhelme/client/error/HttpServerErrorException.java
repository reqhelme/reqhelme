package io.reqhelme.client.error;

import io.reqhelme.client.http.ClientRequest;
import io.reqhelme.client.http.HttpHeaders;
import io.reqhelme.client.http.HttpStatus;

/** 5xx response. */
public class HttpServerErrorException extends HttpStatusException {

    public HttpServerErrorException(HttpStatus status, HttpHeaders headers, byte[] body, boolean truncated,
                                    ClientRequest request, ErrorBodyReader bodyReader) {
        super(status, headers, body, truncated, request, bodyReader);
    }
}

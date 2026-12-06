package io.github.reqhelme.client.error;

import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpStatus;

/** 5xx response. */
public class HttpServerErrorException extends HttpStatusException {

    public HttpServerErrorException(HttpStatus status, HttpHeaders headers, byte[] body, boolean truncated,
                                    ClientRequest request, ErrorBodyReader bodyReader) {
        super(status, headers, body, truncated, request, bodyReader);
    }
}

package io.github.reqhelme.client.error;

import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpStatus;

/** 4xx response. */
public class HttpClientErrorException extends HttpStatusException {

    public HttpClientErrorException(HttpStatus status, HttpHeaders headers, byte[] body, boolean truncated,
                                    ClientRequest request, ErrorBodyReader bodyReader) {
        super(status, headers, body, truncated, request, bodyReader);
    }
}

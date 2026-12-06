package io.reqhelme.client.error;

import io.reqhelme.client.http.ClientRequest;
import io.reqhelme.client.http.HttpHeaders;
import io.reqhelme.client.http.HttpStatus;

/** 4xx response. */
public class HttpClientErrorException extends HttpStatusException {

    public HttpClientErrorException(HttpStatus status, HttpHeaders headers, byte[] body, boolean truncated,
                                    ClientRequest request, ErrorBodyReader bodyReader) {
        super(status, headers, body, truncated, request, bodyReader);
    }
}

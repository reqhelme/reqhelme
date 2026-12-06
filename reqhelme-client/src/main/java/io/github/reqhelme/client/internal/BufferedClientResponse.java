package io.github.reqhelme.client.internal;

import io.github.reqhelme.client.http.ClientResponse;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpStatus;
import io.github.reqhelme.core.exception.ReqHelmeException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;

final class BufferedClientResponse implements ClientResponse {

    static final int MAX_BUFFERED_BYTES = 16 * 1024 * 1024;

    private final HttpStatus status;
    private final HttpHeaders headers;
    private final byte[] body;

    private BufferedClientResponse(HttpStatus status, HttpHeaders headers, byte[] body) {
        this.status = status;
        this.headers = headers;
        this.body = body;
    }

    static ClientResponse of(HttpStatus status, HttpHeaders headers, byte[] body) {
        return new BufferedClientResponse(status, headers, body);
    }

    static ClientResponse buffer(ClientResponse response) throws IOException {
        try {
            byte[] bytes = response.body().readNBytes(MAX_BUFFERED_BYTES + 1);
            if (bytes.length > MAX_BUFFERED_BYTES) {
                throw new ReqHelmeException("Response body exceeds the buffering limit of "
                        + MAX_BUFFERED_BYTES + " bytes");
            }
            return new BufferedClientResponse(response.status(), response.headers(), bytes);
        } finally {
            response.close();
        }
    }

    @Override
    public HttpStatus status() {
        return status;
    }

    @Override
    public HttpHeaders headers() {
        return headers;
    }

    @Override
    public InputStream body() {
        return new ByteArrayInputStream(body);
    }

    @Override
    public void close() {
    }
}

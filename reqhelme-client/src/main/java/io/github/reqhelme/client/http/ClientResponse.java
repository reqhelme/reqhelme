package io.github.reqhelme.client.http;

import java.io.IOException;
import java.io.InputStream;

/**
 * Raw HTTP response. Owns the underlying connection resources until {@link #close()} is called;
 * closing is idempotent. The body stream is bound to the request deadline and cancellation.
 */
public interface ClientResponse extends AutoCloseable {

    HttpStatus status();

    /** Read-only response headers. */
    HttpHeaders headers();

    /**
     * The response body stream (empty stream when there is no body). May be read once unless the
     * response was buffered.
     */
    InputStream body() throws IOException;

    /** Releases the response and its connection. Idempotent; never throws. */
    @Override
    void close();
}

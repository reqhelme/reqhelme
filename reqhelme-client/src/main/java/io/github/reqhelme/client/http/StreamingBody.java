package io.github.reqhelme.client.http;

import java.io.IOException;
import java.io.OutputStream;

/**
 * Writes a request body directly to the transport without buffering it in memory. Streaming
 * bodies are non-repeatable: they are never replayed automatically (retries, auth replay).
 * Do not close the stream; the library closes it.
 */
@FunctionalInterface
public interface StreamingBody {

    void writeTo(OutputStream outputStream) throws IOException;
}

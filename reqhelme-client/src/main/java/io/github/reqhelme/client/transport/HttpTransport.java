package io.github.reqhelme.client.transport;

import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.client.http.ClientResponse;
import io.github.reqhelme.core.ExecutionContext;

import java.io.IOException;

/**
 * Transport SPI. Implementations perform one physical exchange and must:
 * <ul>
 *   <li>bound every wait by {@code context.deadline()};</li>
 *   <li>register an abort hook on {@code context.cancellation()} so cancellation interrupts
 *       connect/send/wait and any body stream;</li>
 *   <li>return a response whose body stream honors the deadline and cancellation and whose
 *       {@code close()} is idempotent;</li>
 *   <li>throw normalized {@link io.github.reqhelme.core.exception.ReqHelmeException}s where the failure
 *       category is known.</li>
 * </ul>
 * Transport-specific types never appear in the general API.
 */
public interface HttpTransport extends AutoCloseable {

    ClientResponse execute(ClientRequest request, ExecutionContext context) throws IOException;

    /** What this transport can measure and enforce. */
    TransportCapabilities capabilities();

    /**
     * Whether built-in transport options (timeouts, TLS, proxy, HTTP version, body size) may be
     * configured together with this transport, which then ignores them. Only test doubles should
     * return {@code true}, so that application configuration still loads when a test swaps the
     * transport; real transports must be configured directly.
     */
    default boolean ignoresTransportOptions() {
        return false;
    }

    /** Releases owned resources. Must not close resources the transport does not own. */
    @Override
    void close();
}

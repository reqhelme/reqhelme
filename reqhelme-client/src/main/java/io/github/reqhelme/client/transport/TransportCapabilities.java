package io.github.reqhelme.client.transport;

/**
 * Declared capabilities of a transport, used to fail fast on incompatible feature combinations
 * instead of silently degrading.
 *
 * @param name                     transport name
 * @param activeCancellation       in-flight exchanges can be aborted
 * @param http2                    HTTP/2 supported
 * @param connectPhaseTimings      DNS/connect/TLS phases are individually measurable
 * @param perRequestConnectTimeout connect timeout can vary per request (otherwise per transport instance)
 * @param writeTimeout             a dedicated write timeout exists (otherwise only the total deadline applies)
 */
public record TransportCapabilities(String name, boolean activeCancellation, boolean http2, boolean connectPhaseTimings,
                                    boolean perRequestConnectTimeout, boolean writeTimeout) {
}

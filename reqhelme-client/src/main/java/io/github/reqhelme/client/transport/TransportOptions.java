package io.github.reqhelme.client.transport;

import java.time.Duration;
import java.util.Objects;

/**
 * Settings that define a physical connection pool. Two clients with equal options share one pool;
 * any difference (TLS identity, proxy, protocol, timeouts) gets a separate pool. Request-level
 * settings such as headers or timeouts never create pools.
 *
 * @param connectTimeout        connect limit, always capped by the request deadline
 * @param readInactivityTimeout maximum gap between body chunks, or {@code null} for none
 * @param http2                 prefer HTTP/2 (with HTTP/1.1 fallback)
 * @param tls                   TLS settings
 * @param proxy                 proxy settings
 * @param maxResponseBodyBytes  responses larger than this fail; {@code -1} for no limit
 */
public record TransportOptions(Duration connectTimeout, Duration readInactivityTimeout, boolean http2,
                               TlsSettings tls, ProxySettings proxy, long maxResponseBodyBytes) {

    public static final TransportOptions DEFAULTS = new TransportOptions(Duration.ofSeconds(5),
            Duration.ofSeconds(15), true, TlsSettings.defaults(), ProxySettings.jvmDefault(), -1);

    public TransportOptions {
        Objects.requireNonNull(connectTimeout, "connectTimeout");
        if (connectTimeout.isNegative() || connectTimeout.isZero()) {
            throw new IllegalArgumentException("connectTimeout must be positive");
        }
        if (readInactivityTimeout != null && (readInactivityTimeout.isNegative() || readInactivityTimeout.isZero())) {
            throw new IllegalArgumentException("readInactivityTimeout must be positive");
        }
        tls = tls == null ? TlsSettings.defaults() : tls;
        proxy = proxy == null ? ProxySettings.jvmDefault() : proxy;
        if (maxResponseBodyBytes < -1 || maxResponseBodyBytes == 0) {
            throw new IllegalArgumentException("maxResponseBodyBytes must be positive or -1");
        }
        tls.validate();
    }

    public TransportOptions withConnectTimeout(Duration value) {
        return new TransportOptions(value, readInactivityTimeout, http2, tls, proxy, maxResponseBodyBytes);
    }

    public TransportOptions withReadInactivityTimeout(Duration value) {
        return new TransportOptions(connectTimeout, value, http2, tls, proxy, maxResponseBodyBytes);
    }

    public TransportOptions withHttp2(boolean value) {
        return new TransportOptions(connectTimeout, readInactivityTimeout, value, tls, proxy, maxResponseBodyBytes);
    }

    public TransportOptions withTls(TlsSettings value) {
        return new TransportOptions(connectTimeout, readInactivityTimeout, http2, value, proxy, maxResponseBodyBytes);
    }

    public TransportOptions withProxy(ProxySettings value) {
        return new TransportOptions(connectTimeout, readInactivityTimeout, http2, tls, value, maxResponseBodyBytes);
    }

    public TransportOptions withMaxResponseBodyBytes(long value) {
        return new TransportOptions(connectTimeout, readInactivityTimeout, http2, tls, proxy, value);
    }
}

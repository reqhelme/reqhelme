package io.github.reqhelme.client;

import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.transport.HttpTransport;
import io.github.reqhelme.client.transport.ProxySettings;
import io.github.reqhelme.client.transport.TlsSettings;
import io.github.reqhelme.client.transport.TransportOptions;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Executor;

/**
 * Named workload class with its own connection pool, executor and concurrency limits, e.g.
 * {@code premium}, {@code standard} and {@code background}. Requests choose a group with
 * {@code .resourceGroup(name)} or through a {@link ResourceGroupResolver}.
 *
 * <p>By default each group gets a dedicated connection pool, so one workload cannot use up the
 * connections another needs. Transport settings that are not overridden are inherited from the
 * client. Groups are created once with the client; requests never create pools. Immutable and
 * thread-safe.
 */
public final class ResourceGroup {

    private final String name;
    private final HttpTransport transport;
    private final boolean sharedConnections;
    private final Duration connectTimeout;
    private final Duration readInactivityTimeout;
    private final TlsSettings tls;
    private final ProxySettings proxy;
    private final Executor executor;
    private final int maxConcurrentRequests;
    private final int maxQueuedRequests;

    private ResourceGroup(String name, HttpTransport transport, boolean sharedConnections, Duration connectTimeout,
                          Duration readInactivityTimeout, TlsSettings tls, ProxySettings proxy, Executor executor,
                          int maxConcurrentRequests, int maxQueuedRequests) {
        this.name = name;
        this.transport = transport;
        this.sharedConnections = sharedConnections;
        this.connectTimeout = connectTimeout;
        this.readInactivityTimeout = readInactivityTimeout;
        this.tls = tls;
        this.proxy = proxy;
        this.executor = executor;
        this.maxConcurrentRequests = maxConcurrentRequests;
        this.maxQueuedRequests = maxQueuedRequests;
    }

    /** A group with a dedicated pool, 100 concurrent requests and 1000 queued. */
    public static ResourceGroup named(String name) {
        if (!HttpHeaders.isToken(name)) {
            throw new IllegalArgumentException("Resource group names must be simple tokens: " + name);
        }
        return new ResourceGroup(name, null, false, null, null, null, null, null, 100, 1000);
    }

    private ResourceGroup copy(HttpTransport transport, boolean sharedConnections, Duration connectTimeout,
                               Duration readInactivityTimeout, TlsSettings tls, ProxySettings proxy, Executor executor,
                               int maxConcurrentRequests, int maxQueuedRequests) {
        return new ResourceGroup(name, transport, sharedConnections, connectTimeout, readInactivityTimeout, tls, proxy,
                executor, maxConcurrentRequests, maxQueuedRequests);
    }

    /** Uses a user-owned transport for this group; it is never closed by ReqHelme. */
    public ResourceGroup transport(HttpTransport transport) {
        return copy(Objects.requireNonNull(transport, "transport"), false, connectTimeout, readInactivityTimeout, tls,
                proxy, executor, maxConcurrentRequests, maxQueuedRequests);
    }

    /**
     * Shares connections with other clients and groups that have equal transport settings; only
     * the executor and limits are isolated.
     */
    public ResourceGroup sharedConnections() {
        return copy(null, true, connectTimeout, readInactivityTimeout, tls, proxy, executor, maxConcurrentRequests,
                maxQueuedRequests);
    }

    public ResourceGroup connectTimeout(Duration value) {
        return copy(transport, sharedConnections, positive(value, "connectTimeout"), readInactivityTimeout, tls, proxy,
                executor, maxConcurrentRequests, maxQueuedRequests);
    }

    public ResourceGroup readInactivityTimeout(Duration value) {
        return copy(transport, sharedConnections, connectTimeout, positive(value, "readInactivityTimeout"), tls, proxy,
                executor, maxConcurrentRequests, maxQueuedRequests);
    }

    /** TLS settings for this group's connections, e.g. a separate client certificate. */
    public ResourceGroup tls(TlsSettings value) {
        return copy(transport, sharedConnections, connectTimeout, readInactivityTimeout,
                Objects.requireNonNull(value, "tls"), proxy, executor, maxConcurrentRequests, maxQueuedRequests);
    }

    public ResourceGroup proxy(ProxySettings value) {
        return copy(transport, sharedConnections, connectTimeout, readInactivityTimeout, tls,
                Objects.requireNonNull(value, "proxy"), executor, maxConcurrentRequests, maxQueuedRequests);
    }

    /** Executor for async requests of this group (user-owned, never closed). */
    public ResourceGroup executor(Executor value) {
        return copy(transport, sharedConnections, connectTimeout, readInactivityTimeout, tls, proxy,
                Objects.requireNonNull(value, "executor"), maxConcurrentRequests, maxQueuedRequests);
    }

    public ResourceGroup maxConcurrentRequests(int max) {
        if (max < 1) {
            throw new IllegalArgumentException("maxConcurrentRequests must be >= 1");
        }
        return copy(transport, sharedConnections, connectTimeout, readInactivityTimeout, tls, proxy, executor, max,
                maxQueuedRequests);
    }

    public ResourceGroup maxQueuedRequests(int max) {
        if (max < 0) {
            throw new IllegalArgumentException("maxQueuedRequests must be >= 0");
        }
        return copy(transport, sharedConnections, connectTimeout, readInactivityTimeout, tls, proxy, executor,
                maxConcurrentRequests, max);
    }

    public String name() {
        return name;
    }

    public HttpTransport transport() {
        return transport;
    }

    public boolean isSharedConnections() {
        return sharedConnections;
    }

    public Executor executor() {
        return executor;
    }

    public int maxConcurrentRequests() {
        return maxConcurrentRequests;
    }

    public int maxQueuedRequests() {
        return maxQueuedRequests;
    }

    /** Whether this group changes any transport setting inherited from the client. */
    public boolean hasTransportOverrides() {
        return connectTimeout != null || readInactivityTimeout != null || tls != null || proxy != null;
    }

    /** The client's options with this group's overrides applied. */
    public TransportOptions applyOverrides(TransportOptions clientOptions) {
        TransportOptions options = clientOptions;
        if (connectTimeout != null) {
            options = options.withConnectTimeout(connectTimeout);
        }
        if (readInactivityTimeout != null) {
            options = options.withReadInactivityTimeout(readInactivityTimeout);
        }
        if (tls != null) {
            options = options.withTls(tls);
        }
        if (proxy != null) {
            options = options.withProxy(proxy);
        }
        return options;
    }

    private static Duration positive(Duration value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    @Override
    public String toString() {
        return "ResourceGroup[" + name + ", maxConcurrent=" + maxConcurrentRequests + "]";
    }
}

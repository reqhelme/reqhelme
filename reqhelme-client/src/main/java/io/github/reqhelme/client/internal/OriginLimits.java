package io.github.reqhelme.client.internal;

import io.github.reqhelme.client.http.ClientResponse;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpStatus;
import io.github.reqhelme.client.http.UriSchemes;
import io.github.reqhelme.core.ConcurrencyLimiter;
import io.github.reqhelme.core.ExecutionContext;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-origin ({@code scheme://host:port}) concurrency limits of one client, applied to each physical
 * send, so retries, redirects and load-balanced endpoints count against the origin actually called.
 * A permit is held until the response is closed. The number of tracked origins is bounded; beyond
 * it, sends to new origins share one overflow limiter.
 */
final class OriginLimits {

    static final int MAX_ORIGINS = 1_000;
    private static final String OVERFLOW = "(other origins)";

    private final int maxPerOrigin;
    private final int maxQueued;
    private final ConcurrentHashMap<String, ConcurrencyLimiter> limiters = new ConcurrentHashMap<>();

    OriginLimits(int maxPerOrigin, int maxQueued) {
        this.maxPerOrigin = maxPerOrigin;
        this.maxQueued = maxQueued;
    }

    interface Send {
        ClientResponse send() throws IOException;
    }

    ClientResponse send(URI uri, ExecutionContext context, Send send) throws IOException {
        ConcurrencyLimiter.Permit permit = limiter(uri).acquire(context);
        try {
            return new PermitResponse(send.send(), permit);
        } catch (IOException | RuntimeException | Error e) {
            permit.close();
            throw e;
        }
    }

    ConcurrencyLimiter limiter(URI uri) {
        String origin = uri.getScheme().toLowerCase(Locale.ROOT) + "://" + uri.getHost().toLowerCase(Locale.ROOT) + ':'
                + UriSchemes.effectivePort(uri);
        ConcurrencyLimiter existing = limiters.get(origin);
        if (existing != null) {
            return existing;
        }
        String key = limiters.size() >= MAX_ORIGINS ? OVERFLOW : origin;
        return limiters.computeIfAbsent(key, k -> new ConcurrencyLimiter("origin " + k, maxPerOrigin, maxQueued));
    }

    /** Releases the origin permit when the response is closed. */
    private static final class PermitResponse implements ClientResponse {
        private final ClientResponse delegate;
        private final ConcurrencyLimiter.Permit permit;

        PermitResponse(ClientResponse delegate, ConcurrencyLimiter.Permit permit) {
            this.delegate = delegate;
            this.permit = permit;
        }

        @Override
        public HttpStatus status() {
            return delegate.status();
        }

        @Override
        public HttpHeaders headers() {
            return delegate.headers();
        }

        @Override
        public InputStream body() throws IOException {
            return delegate.body();
        }

        @Override
        public void close() {
            try {
                delegate.close();
            } finally {
                permit.close();
            }
        }
    }
}

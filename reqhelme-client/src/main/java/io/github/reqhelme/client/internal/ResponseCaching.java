package io.github.reqhelme.client.internal;

import io.github.reqhelme.client.cache.CacheFallbackTrigger;
import io.github.reqhelme.client.cache.CachedResponse;
import io.github.reqhelme.client.cache.InMemoryResponseCache;
import io.github.reqhelme.client.cache.ResponseCache;
import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.client.http.ClientResponse;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpStatus;
import io.github.reqhelme.client.observe.RequestSummary;
import io.github.reqhelme.client.resilience.CircuitBreakerOpenException;
import io.github.reqhelme.core.CancellationReason;
import io.github.reqhelme.core.ExecutionContext;
import io.github.reqhelme.core.exception.ReqHelmeException;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import io.github.reqhelme.core.exception.TransportException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * GET caching, cached fallback and deduplication around the network attempts.
 *
 * <ul>
 *   <li>Cache-first ({@code ttl}): a fresh entry is returned without any network call.</li>
 *   <li>Network-first fallback ({@code fallbackMaxAge}): the network is always tried; on an eligible
 *       failure the newest stored response younger than {@code fallbackMaxAge} is returned.</li>
 *   <li>Only 200 responses are stored, never fallbacks or failures; serving an entry never changes
 *       its age; {@code no-store} and {@code Vary: *} responses are not stored; shared caches skip
 *       {@code private} responses.</li>
 * </ul>
 */
final class ResponseCaching {

    @FunctionalInterface
    interface Network {
        ClientResponse send(ExecutionContext context) throws IOException;
    }

    private static final Set<String> IDENTITY_HEADERS = HttpHeaders.CREDENTIAL_HEADER_KEYS;
    private static final Set<Integer> GATEWAY_STATUSES = Set.of(502, 503, 504);

    private ResponseCaching() {
    }

    static ClientResponse execute(ClientRequest request, ExecutionContext context, CacheSettings settings,
                                  ResponseCache cache, Deduplicator deduplicator, Object authIdentity,
                                  ExecutionState state, Clock clock, Network network) throws IOException {
        String key = key(request, settings, authIdentity);
        if (settings.ttl() != null) {
            CachedResponse hit = cache.get(key);
            if (hit != null && hit.isFresh(clock.instant()) && varyMatches(hit, request)) {
                state.source = RequestSummary.Source.CACHE;
                return toResponse(hit);
            }
        }
        ClientResponse response;
        try {
            response = settings.deduplicate()
                    ? deduplicator.execute(key, context, network)
                    : network.send(context);
        } catch (IOException | RuntimeException failure) {
            CachedResponse fallback = fallbackFor(failure, context, settings, cache, key, request, clock);
            if (fallback != null) {
                state.source = RequestSummary.Source.CACHE_FALLBACK;
                state.recoveredFrom = failure instanceof RuntimeException r ? r
                        : Failures.translate(failure, context);
                return toResponse(fallback);
            }
            throw failure;
        }
        int status = response.status().value();
        if (settings.fallbackMaxAge() != null && settings.triggers().contains(CacheFallbackTrigger.GATEWAY_ERROR)
                && GATEWAY_STATUSES.contains(status)) {
            CachedResponse fallback = usable(cache.get(key), settings.fallbackMaxAge(), request, clock);
            if (fallback != null) {
                response.close();
                state.source = RequestSummary.Source.CACHE_FALLBACK;
                return toResponse(fallback);
            }
        }
        if (status == 200 && settings.stores()) {
            return store(response, request, key, settings, cache, clock);
        }
        return response;
    }

    private static CachedResponse fallbackFor(Throwable failure, ExecutionContext context, CacheSettings settings,
                                              ResponseCache cache, String key, ClientRequest request, Clock clock) {
        if (settings.fallbackMaxAge() == null) {
            return null;
        }
        CancellationReason reason = context.cancellation().reason();
        if (reason != null && reason != CancellationReason.DEADLINE) {
            return null;
        }
        ReqHelmeException normalized = find(failure);
        boolean eligible = (reason == CancellationReason.DEADLINE || normalized instanceof ReqHelmeTimeoutException)
                ? settings.triggers().contains(CacheFallbackTrigger.TIMEOUT)
                : normalized instanceof TransportException transport
                        && (transport.getKind() == TransportException.Kind.CONNECT
                        || transport.getKind() == TransportException.Kind.DNS)
                        ? settings.triggers().contains(CacheFallbackTrigger.CONNECTION_FAILURE)
                        : normalized instanceof CircuitBreakerOpenException
                        && settings.triggers().contains(CacheFallbackTrigger.CIRCUIT_OPEN);
        return eligible ? usable(cache.get(key), settings.fallbackMaxAge(), request, clock) : null;
    }

    private static CachedResponse usable(CachedResponse entry, Duration maxAge, ClientRequest request, Clock clock) {
        if (entry == null || !varyMatches(entry, request)) {
            return null;
        }
        return entry.age(clock.instant()).compareTo(maxAge) < 0 ? entry : null;
    }

    private static ClientResponse store(ClientResponse response, ClientRequest request, String key,
                                        CacheSettings settings, ResponseCache cache, Clock clock) throws IOException {
        HttpHeaders headers = response.headers();
        CacheControl control = CacheControl.parse(headers.get(HttpHeaders.CACHE_CONTROL));
        String vary = String.join(",", headers.get(HttpHeaders.VARY));
        if (control.noStore || vary.contains(VARY_ANY) || (control.isPrivate && cache.isShared())) {
            return response;
        }
        long declared = headers.getContentLength();
        if (declared > InMemoryResponseCache.MAX_ENTRY_BYTES) {
            return response;
        }
        InputStream body = response.body();
        byte[] bytes = body.readNBytes(InMemoryResponseCache.MAX_ENTRY_BYTES + 1);
        if (bytes.length > InMemoryResponseCache.MAX_ENTRY_BYTES) {
            return new StreamResponse(response, new SequenceInputStream(new ByteArrayInputStream(bytes), body));
        }
        response.close();
        Duration fresh = settings.ttl() != null ? settings.ttl() : Duration.ZERO;
        if (control.maxAge != null && control.maxAge.compareTo(fresh) < 0) {
            fresh = control.maxAge;
        }
        if (control.noCache) {
            fresh = Duration.ZERO;
        }
        CachedResponse entry = new CachedResponse(200, headers, bytes, clock.instant(), fresh,
                varyValues(vary, request));
        cache.put(key, entry);
        return toResponse(entry);
    }

    /**
     * Identity-aware key: method, normalized URI, partition, the client's auth provider, explicit
     * credential headers (hashed) and the requested representation.
     */
    static String key(ClientRequest request, CacheSettings settings, Object authIdentity) {
        StringBuilder sb = new StringBuilder(128);
        sb.append(request.method().name()).append(' ')
                .append(request.uri().getScheme().toLowerCase(Locale.ROOT)).append("://")
                .append(request.uri().getHost().toLowerCase(Locale.ROOT)).append(':').append(request.uri().getPort())
                .append(request.uri().getRawPath() == null ? "" : request.uri().getRawPath());
        if (request.uri().getRawQuery() != null) {
            sb.append('?').append(request.uri().getRawQuery());
        }
        sb.append("|p=").append(settings.partition() == null ? "" : settings.partition());
        sb.append("|a=").append(authIdentity == null ? "" : Integer.toHexString(System.identityHashCode(authIdentity)));
        StringBuilder credentials = new StringBuilder();
        request.headers().forEach((name, values) -> {
            if (IDENTITY_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                credentials.append(name.toLowerCase(Locale.ROOT)).append('=').append(String.join(",", values)).append(';');
            }
        });
        if (!credentials.isEmpty()) {
            sb.append("|c=").append(sha256(credentials.toString()));
        }
        sb.append("|accept=").append(String.join(",", request.headers().get(HttpHeaders.ACCEPT)));
        return sb.toString();
    }

    private static Map<String, String> varyValues(String vary, ClientRequest request) {
        Map<String, String> values = new LinkedHashMap<>();
        for (String name : vary.split(",")) {
            String trimmed = name.trim().toLowerCase(Locale.ROOT);
            if (!trimmed.isEmpty() && !IDENTITY_HEADERS.contains(trimmed)) {
                values.put(trimmed, String.join(",", request.headers().get(trimmed)));
            }
        }
        return values;
    }

    private static boolean varyMatches(CachedResponse entry, ClientRequest request) {
        for (Map.Entry<String, String> vary : entry.varyValues().entrySet()) {
            if (!vary.getValue().equals(String.join(",", request.headers().get(vary.getKey())))) {
                return false;
            }
        }
        return true;
    }

    private static ClientResponse toResponse(CachedResponse entry) {
        return BufferedClientResponse.of(HttpStatus.of(entry.status()), entry.headers(), entry.body());
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ReqHelmeException find(Throwable failure) {
        Throwable current = failure;
        for (int depth = 0; current != null && depth < 10; depth++) {
            if (current instanceof ReqHelmeException reqHelme) {
                return reqHelme;
            }
            current = current.getCause();
        }
        return null;
    }

    private static final String VARY_ANY = "*";

    private record CacheControl(boolean noStore, boolean noCache, boolean isPrivate, Duration maxAge) {
        private static final String NO_STORE = "no-store";
        private static final String NO_CACHE = "no-cache";
        private static final String PRIVATE = "private";
        private static final String MAX_AGE = "max-age=";

        static CacheControl parse(List<String> values) {
            boolean noStore = false;
            boolean noCache = false;
            boolean isPrivate = false;
            Duration maxAge = null;
            for (String value : values) {
                for (String directive : value.split(",")) {
                    String d = directive.trim().toLowerCase(Locale.ROOT);
                    if (d.equals(NO_STORE)) {
                        noStore = true;
                    } else if (d.equals(NO_CACHE)) {
                        noCache = true;
                    } else if (d.equals(PRIVATE)) {
                        isPrivate = true;
                    } else if (d.startsWith(MAX_AGE)) {
                        try {
                            maxAge = Duration.ofSeconds(Long.parseLong(d.substring(MAX_AGE.length()).trim()));
                        } catch (NumberFormatException ignored) {
                            // malformed max-age is ignored, the caller's TTL applies
                        }
                    }
                }
            }
            return new CacheControl(noStore, noCache, isPrivate, maxAge);
        }
    }

    /** Response whose body was partly read while checking the size limit. */
    private record StreamResponse(ClientResponse delegate, InputStream stream) implements ClientResponse {
        @Override
        public HttpStatus status() {
            return delegate.status();
        }

        @Override
        public HttpHeaders headers() {
            return delegate.headers();
        }

        @Override
        public InputStream body() {
            return stream;
        }

        @Override
        public void close() {
            delegate.close();
        }
    }
}

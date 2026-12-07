package io.github.reqhelme.client.internal;

import io.github.reqhelme.client.http.UriSchemes;
import io.github.reqhelme.client.resilience.CircuitBreaker;
import io.github.reqhelme.client.resilience.CircuitBreakerPolicy;
import io.github.reqhelme.core.MonotonicClock;

import java.net.URI;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Circuit breakers of one client. With {@code ORIGIN} scope there is one breaker per origin, capped
 * at {@value #MAX_ORIGINS}; further origins share one overflow breaker, so dynamic URLs cannot grow
 * state without bound.
 */
final class BreakerRegistry {

    static final int MAX_ORIGINS = 256;

    private final String clientName;
    private final CircuitBreakerPolicy policy;
    private final MonotonicClock clock;
    private final CircuitBreaker clientBreaker;
    private final Map<String, CircuitBreaker> byOrigin = new ConcurrentHashMap<>();

    BreakerRegistry(String clientName, CircuitBreakerPolicy policy, MonotonicClock clock) {
        this.clientName = clientName == null ? "client" : clientName;
        this.policy = policy;
        this.clock = clock;
        this.clientBreaker = new CircuitBreaker(this.clientName, policy, clock);
    }

    CircuitBreakerPolicy policy() {
        return policy;
    }

    CircuitBreaker forUri(URI uri) {
        if (policy.scope() == CircuitBreakerPolicy.Scope.CLIENT || uri.getHost() == null) {
            return clientBreaker;
        }
        String scheme = uri.getScheme() == null ? UriSchemes.HTTP : uri.getScheme().toLowerCase(Locale.ROOT);
        int port = UriSchemes.effectivePort(scheme, uri.getPort());
        String origin = scheme + "://" + uri.getHost().toLowerCase(Locale.ROOT) + ":" + port;
        CircuitBreaker existing = byOrigin.get(origin);
        if (existing != null) {
            return existing;
        }
        if (byOrigin.size() >= MAX_ORIGINS) {
            return clientBreaker;
        }
        return byOrigin.computeIfAbsent(origin, o -> new CircuitBreaker(clientName + " " + o, policy, clock));
    }
}

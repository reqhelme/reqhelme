package io.github.reqhelme.client.routing;

import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.client.http.ClientResponse;
import io.github.reqhelme.client.http.HttpStatus;
import io.github.reqhelme.client.interceptor.ClientInterceptor;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ReqHelmeException;
import io.github.reqhelme.core.exception.ReqHelmeIOException;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Client-side load balancing for one logical service, as a request interceptor. Requests whose URI
 * host equals the service name ({@code http://orders/...}) are sent to one of its endpoints; all
 * other requests pass through untouched.
 *
 * <pre>{@code
 * LoadBalancer orders = LoadBalancer.builder("orders")
 *         .endpoint(Endpoint.of("https://orders-a.internal:8443", 2))
 *         .endpoint(Endpoint.of("https://orders-b.internal:8443", 1))
 *         .endpoint(Endpoint.of("https://orders-dr.internal:8443", 1, 1))   // used only if tier 0 is down
 *         .build();
 * ReqHelmeClient client = ReqHelmeClient.builder().requestInterceptor(orders).build();
 * client.get().uri("https://orders/orders/{id}", id).retrieve().body(Order.class);
 * }</pre>
 *
 * <p>Selection uses the lowest priority tier with a healthy endpoint, then the configured strategy.
 * An endpoint is ejected for a cooldown after consecutive failures (connection failures and 502,
 * 503, 504 responses); if every endpoint is ejected, the one ejected longest ago is tried. Failover
 * to another endpoint happens only when the request was definitely not sent
 * ({@link RemoteOutcome#NOT_SENT}), so it never duplicates work. Retries configured on the client
 * run per endpoint, inside this interceptor.
 *
 * <p>Credentials are resolved after interceptors, against the real endpoint host, so the client's
 * auth host scoping applies to endpoints, not to the logical name. Dynamic endpoints from a
 * discovery source are used only if their host is in {@link Builder#allowedHosts}, when set.
 *
 * <p>Thread-safe.
 */
public final class LoadBalancer implements ClientInterceptor {

    /** How to choose among healthy endpoints of one tier. */
    public enum Strategy {
        /** Rotates through endpoints, repeating each by its weight. */
        ROUND_ROBIN,
        /** Random choice proportional to weight. */
        WEIGHTED_RANDOM,
        /** Fewest requests currently waiting for a response, weight-adjusted; ties broken randomly. */
        LEAST_IN_FLIGHT
    }

    private static final Set<Integer> UNHEALTHY_STATUSES = Set.of(
            HttpStatus.BAD_GATEWAY.value(), HttpStatus.SERVICE_UNAVAILABLE.value(), HttpStatus.GATEWAY_TIMEOUT.value());

    private final String service;
    private final List<Endpoint> staticEndpoints;
    private final Supplier<List<Endpoint>> discovery;
    private final Set<String> allowedHosts;
    private final Strategy strategy;
    private final int failuresToEject;
    private final long cooldownNanos;
    private final int maxFailovers;
    private final Map<String, Health> health = new ConcurrentHashMap<>();
    private final AtomicLong roundRobin = new AtomicLong();

    private LoadBalancer(Builder builder) {
        this.service = builder.service;
        this.staticEndpoints = List.copyOf(builder.endpoints);
        this.discovery = builder.discovery;
        this.allowedHosts = Set.copyOf(builder.allowedHosts);
        this.strategy = builder.strategy;
        this.failuresToEject = builder.failuresToEject;
        this.cooldownNanos = builder.cooldown.toNanos();
        this.maxFailovers = builder.maxFailovers;
    }

    public static Builder builder(String service) {
        return new Builder(service);
    }

    public String service() {
        return service;
    }

    @Override
    public ClientResponse intercept(ClientRequest request, Chain chain) throws IOException {
        if (!service.equalsIgnoreCase(request.uri().getHost())) {
            return chain.proceed(request);
        }
        List<Endpoint> candidates = endpoints();
        if (candidates.isEmpty()) {
            throw new IllegalStateException("No endpoints for service '" + service + "'");
        }
        Set<String> tried = new HashSet<>();
        RuntimeException lastFailure = null;
        for (int attempt = 0; attempt <= maxFailovers; attempt++) {
            Endpoint endpoint = choose(candidates, tried);
            if (endpoint == null) {
                break;
            }
            tried.add(endpoint.authority());
            Health state = health(endpoint);
            state.inFlight.incrementAndGet();
            try {
                ClientResponse response = chain.proceed(request.mutate().uri(rewrite(request.uri(), endpoint)).build());
                if (UNHEALTHY_STATUSES.contains(response.status().value())) {
                    state.failure();
                } else {
                    state.success();
                }
                return response;
            } catch (IOException | RuntimeException e) {
                state.failure();
                ReqHelmeException failure = unwrap(e);
                if (failure == null || failure.getRemoteOutcome() != RemoteOutcome.NOT_SENT) {
                    throw e;
                }
                lastFailure = failure;
            } finally {
                state.inFlight.decrementAndGet();
            }
        }
        if (lastFailure == null) {
            throw new IllegalStateException("No endpoint of service '" + service + "' could be tried");
        }
        throw lastFailure;
    }

    /** Endpoints currently known for the service. */
    public List<Endpoint> endpoints() {
        if (discovery == null) {
            return staticEndpoints;
        }
        List<Endpoint> discovered = discovery.get();
        List<Endpoint> all = new ArrayList<>(staticEndpoints);
        if (discovered != null) {
            for (Endpoint endpoint : discovered) {
                if (allowedHosts.isEmpty() || allowedHosts.contains(endpoint.uri().getHost().toLowerCase(Locale.ROOT))) {
                    all.add(endpoint);
                }
            }
        }
        return all;
    }

    /** Whether the endpoint is currently ejected. */
    public boolean isEjected(Endpoint endpoint) {
        return health(endpoint).ejected(System.nanoTime());
    }

    private Endpoint choose(List<Endpoint> candidates, Set<String> tried) {
        long now = System.nanoTime();
        List<Endpoint> available = new ArrayList<>(candidates.size());
        for (Endpoint endpoint : candidates) {
            if (!tried.contains(endpoint.authority())) {
                available.add(endpoint);
            }
        }
        if (available.isEmpty()) {
            return null;
        }
        int bestTier = Integer.MAX_VALUE;
        for (Endpoint endpoint : available) {
            if (!health(endpoint).ejected(now)) {
                bestTier = Math.min(bestTier, endpoint.priority());
            }
        }
        if (bestTier == Integer.MAX_VALUE) {
            Endpoint oldest = available.getFirst();
            for (Endpoint endpoint : available) {
                if (health(endpoint).ejectedAt < health(oldest).ejectedAt) {
                    oldest = endpoint;
                }
            }
            return oldest;
        }
        List<Endpoint> tier = new ArrayList<>();
        for (Endpoint endpoint : available) {
            if (endpoint.priority() == bestTier && !health(endpoint).ejected(now)) {
                tier.add(endpoint);
            }
        }
        return switch (strategy) {
            case ROUND_ROBIN -> roundRobin(tier);
            case WEIGHTED_RANDOM -> weightedRandom(tier);
            case LEAST_IN_FLIGHT -> leastInFlight(tier);
        };
    }

    private Endpoint roundRobin(List<Endpoint> tier) {
        int total = totalWeight(tier);
        long slot = Math.floorMod(roundRobin.getAndIncrement(), (long) total);
        for (Endpoint endpoint : tier) {
            slot -= endpoint.weight();
            if (slot < 0) {
                return endpoint;
            }
        }
        return tier.getLast();
    }

    private static Endpoint weightedRandom(List<Endpoint> tier) {
        int pick = ThreadLocalRandom.current().nextInt(totalWeight(tier));
        for (Endpoint endpoint : tier) {
            pick -= endpoint.weight();
            if (pick < 0) {
                return endpoint;
            }
        }
        return tier.getLast();
    }

    private Endpoint leastInFlight(List<Endpoint> tier) {
        Endpoint best = null;
        double bestLoad = Double.MAX_VALUE;
        int ties = 0;
        for (Endpoint endpoint : tier) {
            double load = (double) health(endpoint).inFlight.get() / endpoint.weight();
            if (load < bestLoad) {
                best = endpoint;
                bestLoad = load;
                ties = 1;
            } else if (load == bestLoad && ThreadLocalRandom.current().nextInt(++ties) == 0) {
                best = endpoint;
            }
        }
        return best;
    }

    private static int totalWeight(List<Endpoint> tier) {
        int total = 0;
        for (Endpoint endpoint : tier) {
            total += endpoint.weight();
        }
        return total;
    }

    private Health health(Endpoint endpoint) {
        return health.computeIfAbsent(endpoint.authority(), key -> new Health());
    }

    private static ReqHelmeException unwrap(Exception e) {
        if (e instanceof ReqHelmeException failure) {
            return failure;
        }
        if (e instanceof ReqHelmeIOException wrapped) {
            return wrapped.getFailure();
        }
        return null;
    }

    static URI rewrite(URI original, Endpoint endpoint) {
        URI base = endpoint.uri();
        String basePath = base.getRawPath() == null ? "" : base.getRawPath();
        if (basePath.endsWith("/")) {
            basePath = basePath.substring(0, basePath.length() - 1);
        }
        String path = original.getRawPath() == null || original.getRawPath().isEmpty() ? "/" : original.getRawPath();
        StringBuilder sb = new StringBuilder(base.getScheme()).append("://").append(base.getRawAuthority())
                .append(basePath).append(path);
        if (original.getRawQuery() != null) {
            sb.append('?').append(original.getRawQuery());
        }
        try {
            return new URI(sb.toString());
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Cannot route " + ClientRequest.redactedUri(original), e);
        }
    }

    /** Passive health of one endpoint. */
    private final class Health {
        private final AtomicInteger inFlight = new AtomicInteger();
        private final AtomicInteger consecutiveFailures = new AtomicInteger();
        private volatile long ejectedAt = Long.MIN_VALUE;
        private volatile boolean ejected;

        boolean ejected(long now) {
            return ejected && now - ejectedAt < cooldownNanos;
        }

        void success() {
            consecutiveFailures.set(0);
            ejected = false;
        }

        void failure() {
            if (consecutiveFailures.incrementAndGet() >= failuresToEject) {
                ejectedAt = System.nanoTime();
                ejected = true;
                consecutiveFailures.set(0);
            }
        }
    }

    public static final class Builder {

        private final String service;
        private final List<Endpoint> endpoints = new ArrayList<>();
        private Supplier<List<Endpoint>> discovery;
        private final Set<String> allowedHosts = new HashSet<>();
        private Strategy strategy = Strategy.ROUND_ROBIN;
        private int failuresToEject = 3;
        private Duration cooldown = Duration.ofSeconds(30);
        private int maxFailovers = 1;

        private Builder(String service) {
            Objects.requireNonNull(service, "service");
            if (service.isBlank()) {
                throw new IllegalArgumentException("service must not be blank");
            }
            this.service = service;
        }

        public Builder endpoint(Endpoint endpoint) {
            endpoints.add(Objects.requireNonNull(endpoint, "endpoint"));
            return this;
        }

        /**
         * Adds endpoints from a discovery source, asked on every request (cache inside the supplier).
         * Combine with {@link #allowedHosts} so a compromised registry cannot send traffic elsewhere.
         */
        public Builder discovery(Supplier<List<Endpoint>> discovery) {
            this.discovery = Objects.requireNonNull(discovery, "discovery");
            return this;
        }

        /** Hosts discovered endpoints may use; static endpoints are always allowed. */
        public Builder allowedHosts(String... hosts) {
            for (String host : hosts) {
                allowedHosts.add(Objects.requireNonNull(host, "host").toLowerCase(Locale.ROOT));
            }
            return this;
        }

        public Builder strategy(Strategy strategy) {
            this.strategy = Objects.requireNonNull(strategy, "strategy");
            return this;
        }

        /** Consecutive failures before ejection (default 3) and how long ejection lasts (default 30s). */
        public Builder ejection(int consecutiveFailures, Duration cooldown) {
            if (consecutiveFailures < 1) {
                throw new IllegalArgumentException("consecutiveFailures must be >= 1");
            }
            Objects.requireNonNull(cooldown, "cooldown");
            if (cooldown.isNegative()) {
                throw new IllegalArgumentException("cooldown must not be negative");
            }
            this.failuresToEject = consecutiveFailures;
            this.cooldown = cooldown;
            return this;
        }

        /** Other endpoints to try after a definitely-not-sent failure (default 1, 0 disables failover). */
        public Builder maxFailovers(int maxFailovers) {
            if (maxFailovers < 0) {
                throw new IllegalArgumentException("maxFailovers must be >= 0");
            }
            this.maxFailovers = maxFailovers;
            return this;
        }

        public LoadBalancer build() {
            if (endpoints.isEmpty() && discovery == null) {
                throw new IllegalStateException("Add at least one endpoint or a discovery source");
            }
            return new LoadBalancer(this);
        }
    }
}

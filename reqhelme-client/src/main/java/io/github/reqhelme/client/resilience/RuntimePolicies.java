package io.github.reqhelme.client.resilience;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Policies that can be changed while clients are running, for example from a configuration
 * service, an admin endpoint or a feature flag. Attach it with {@code builder.runtimePolicies(...)};
 * overrides replace the client's own settings until they are cleared.
 *
 * <pre>{@code
 * RuntimePolicies policies = RuntimePolicies.create();
 * ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(url).runtimePolicies(policies).build();
 *
 * policies.update(p -> p.timeout(Duration.ofSeconds(2))
 *         .retry(RetryPolicy.defaults().maxAttempts(2))
 *         .rateLimit(RateLimitPolicy.of(20, Duration.ofSeconds(1))));
 * policies.reset();   // back to the client's own configuration
 * }</pre>
 *
 * <ul>
 *   <li>An update is validated completely and then published as one immutable {@link Snapshot};
 *       a request never sees half of an update.</li>
 *   <li>A request uses the snapshot current when it starts (timeout) or when it is sent (retry,
 *       circuit breaker, rate limit). Settings on a single request still take precedence.</li>
 *   <li>Changing the circuit breaker or rate limit starts them with fresh state. Changing the
 *       concurrency limit lets running requests finish; waiting requests are admitted as capacity
 *       allows. With adaptive concurrency, the controller continues from the new limit.</li>
 *   <li>Listeners receive every change (previous and new snapshot) for audit logs and metrics.</li>
 * </ul>
 * Thread-safe. One instance may serve several clients; each derives its own breaker and limiter.
 */
public final class RuntimePolicies {

    private static final Logger LOG = Logger.getLogger(RuntimePolicies.class.getName());

    /** Receives every published change. Must be fast; exceptions are logged and ignored. */
    @FunctionalInterface
    public interface Listener {
        void onChange(Snapshot previous, Snapshot current);
    }

    /**
     * One published set of overrides. A {@code null} setting means "use the client's own".
     *
     * @param version               increases with every change, starting at 0
     * @param updatedAt             when this snapshot was published
     * @param timeout               total request timeout
     * @param retry                 retry policy; {@link RetryPolicy#NONE} turns retries off
     * @param circuitBreaker        circuit breaker policy
     * @param circuitBreakerOff     {@code true} turns the client's circuit breaker off
     * @param rateLimit             rate limit
     * @param rateLimitOff          {@code true} turns the client's rate limit off
     * @param maxConcurrentRequests concurrency limit of the client
     */
    public record Snapshot(long version, Instant updatedAt, Duration timeout, RetryPolicy retry,
                           CircuitBreakerPolicy circuitBreaker, boolean circuitBreakerOff,
                           RateLimitPolicy rateLimit, boolean rateLimitOff, Integer maxConcurrentRequests) {

        /** Whether nothing is overridden. */
        public boolean isEmpty() {
            return timeout == null && retry == null && circuitBreaker == null && !circuitBreakerOff
                    && rateLimit == null && !rateLimitOff && maxConcurrentRequests == null;
        }
    }

    /** Changes to apply; starts from the current overrides. Not thread-safe; used inside {@link #update}. */
    public static final class Update {

        private Duration timeout;
        private RetryPolicy retry;
        private CircuitBreakerPolicy circuitBreaker;
        private boolean circuitBreakerOff;
        private RateLimitPolicy rateLimit;
        private boolean rateLimitOff;
        private Integer maxConcurrentRequests;

        private Update(Snapshot from) {
            this.timeout = from.timeout();
            this.retry = from.retry();
            this.circuitBreaker = from.circuitBreaker();
            this.circuitBreakerOff = from.circuitBreakerOff();
            this.rateLimit = from.rateLimit();
            this.rateLimitOff = from.rateLimitOff();
            this.maxConcurrentRequests = from.maxConcurrentRequests();
        }

        /** Total timeout per request; {@code null} restores the client's own. */
        public Update timeout(Duration value) {
            if (value != null && (value.isNegative() || value.isZero())) {
                throw new IllegalArgumentException("timeout must be positive");
            }
            this.timeout = value;
            return this;
        }

        /** Retry policy ({@link RetryPolicy#NONE} disables retries); {@code null} restores the client's own. */
        public Update retry(RetryPolicy value) {
            this.retry = value;
            return this;
        }

        /** Circuit breaker policy; {@code null} restores the client's own. */
        public Update circuitBreaker(CircuitBreakerPolicy value) {
            this.circuitBreaker = value;
            this.circuitBreakerOff = false;
            return this;
        }

        /** Turns the circuit breaker off until changed again. */
        public Update noCircuitBreaker() {
            this.circuitBreaker = null;
            this.circuitBreakerOff = true;
            return this;
        }

        /** Rate limit; {@code null} restores the client's own. */
        public Update rateLimit(RateLimitPolicy value) {
            this.rateLimit = value;
            this.rateLimitOff = false;
            return this;
        }

        /** Turns the rate limit off until changed again. */
        public Update noRateLimit() {
            this.rateLimit = null;
            this.rateLimitOff = true;
            return this;
        }

        /** Concurrency limit; {@code null} restores the client's own. */
        public Update maxConcurrentRequests(Integer value) {
            if (value != null && value < 1) {
                throw new IllegalArgumentException("maxConcurrentRequests must be >= 1");
            }
            this.maxConcurrentRequests = value;
            return this;
        }

        /** Removes every override. */
        public Update clear() {
            timeout = null;
            retry = null;
            circuitBreaker = null;
            circuitBreakerOff = false;
            rateLimit = null;
            rateLimitOff = false;
            maxConcurrentRequests = null;
            return this;
        }
    }

    private final AtomicReference<Snapshot> current;
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final Clock clock;

    private RuntimePolicies(Clock clock) {
        this.clock = clock;
        this.current = new AtomicReference<>(new Snapshot(0, clock.instant(), null, null, null, false, null, false,
                null));
    }

    /** No overrides: clients behave as configured until the first update. */
    public static RuntimePolicies create() {
        return new RuntimePolicies(Clock.systemUTC());
    }

    /** For tests: timestamps from {@code clock}. */
    public static RuntimePolicies create(Clock clock) {
        return new RuntimePolicies(Objects.requireNonNull(clock, "clock"));
    }

    public Snapshot current() {
        return current.get();
    }

    /**
     * Applies {@code changes} to the current overrides and publishes the result atomically. If
     * {@code changes} throws, nothing is published. Concurrent updates are applied one after the
     * other, each to the latest snapshot.
     *
     * @return the published snapshot
     */
    public Snapshot update(UnaryOperator<Update> changes) {
        Objects.requireNonNull(changes, "changes");
        while (true) {
            Snapshot previous = current.get();
            Update update = changes.apply(new Update(previous));
            if (update == null) {
                throw new IllegalArgumentException("changes returned null");
            }
            Snapshot next = new Snapshot(previous.version() + 1, clock.instant(), update.timeout, update.retry,
                    update.circuitBreaker, update.circuitBreakerOff, update.rateLimit, update.rateLimitOff,
                    update.maxConcurrentRequests);
            if (current.compareAndSet(previous, next)) {
                notifyListeners(previous, next);
                return next;
            }
        }
    }

    /** Removes every override. */
    public Snapshot reset() {
        return update(Update::clear);
    }

    public void addListener(Listener listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    private void notifyListeners(Snapshot previous, Snapshot next) {
        for (Listener listener : listeners) {
            try {
                listener.onChange(previous, next);
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Runtime policy listener failed", e);
            }
        }
    }

    @Override
    public String toString() {
        return "RuntimePolicies[version=" + current.get().version() + "]";
    }
}

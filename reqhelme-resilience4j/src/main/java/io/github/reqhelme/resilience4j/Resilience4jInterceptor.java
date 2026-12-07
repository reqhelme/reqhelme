package io.github.reqhelme.resilience4j;

import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.client.http.ClientResponse;
import io.github.reqhelme.client.http.HttpStatus;
import io.github.reqhelme.client.interceptor.ClientInterceptor;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RequestNotPermitted;

import java.io.IOException;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * Applies Resilience4j components to requests, for applications that already manage them in a
 * registry (with its configuration, events and metrics). Use either these or ReqHelme's native
 * {@code circuitBreaker()} / {@code rateLimit()}, not both for the same concern.
 *
 * <pre>{@code
 * ReqHelmeClient client = ReqHelmeClient.builder()
 *         .requestInterceptor(Resilience4jInterceptor.builder()
 *                 .circuitBreaker(circuitBreakerRegistry.circuitBreaker("payments"))
 *                 .bulkhead(bulkheadRegistry.bulkhead("payments"))
 *                 .build())
 *         .build();
 * }</pre>
 *
 * <p>Order per request: rate limiter, then bulkhead, then circuit breaker. A request rejected by
 * any of them is never sent and fails with Resilience4j's own exception
 * ({@code RequestNotPermitted}, {@code BulkheadFullException}, {@code CallNotPermittedException}),
 * which client exception handlers can map. The breaker records transport failures and, by default,
 * 5xx responses as failures.
 *
 * <p>Deadlines: Resilience4j waits outside ReqHelme's deadline control, so keep the rate limiter's
 * {@code timeoutDuration} and the bulkhead's {@code maxWaitDuration} short (zero is safest). The
 * bulkhead permit is released when response headers arrive, not when a streamed body ends.
 * Thread-safe.
 */
public final class Resilience4jInterceptor implements ClientInterceptor {

    private final CircuitBreaker circuitBreaker;
    private final Bulkhead bulkhead;
    private final RateLimiter rateLimiter;
    private final Predicate<HttpStatus> failureStatus;

    private Resilience4jInterceptor(Builder builder) {
        this.circuitBreaker = builder.circuitBreaker;
        this.bulkhead = builder.bulkhead;
        this.rateLimiter = builder.rateLimiter;
        this.failureStatus = builder.failureStatus;
    }

    public static Builder builder() {
        return new Builder();
    }

    @Override
    public ClientResponse intercept(ClientRequest request, Chain chain) throws IOException {
        if (rateLimiter != null && !rateLimiter.acquirePermission()) {
            throw RequestNotPermitted.createRequestNotPermitted(rateLimiter);
        }
        if (bulkhead != null && !bulkhead.tryAcquirePermission()) {
            throw BulkheadFullException.createBulkheadFullException(bulkhead);
        }
        try {
            return circuitBreaker == null ? chain.proceed(request) : throughBreaker(request, chain);
        } finally {
            if (bulkhead != null) {
                bulkhead.onComplete();
            }
        }
    }

    private ClientResponse throughBreaker(ClientRequest request, Chain chain) throws IOException {
        circuitBreaker.acquirePermission();
        long start = circuitBreaker.getCurrentTimestamp();
        ClientResponse response;
        try {
            response = chain.proceed(request);
        } catch (IOException | RuntimeException | Error e) {
            circuitBreaker.onError(circuitBreaker.getCurrentTimestamp() - start, circuitBreaker.getTimestampUnit(), e);
            throw e;
        }
        long duration = circuitBreaker.getCurrentTimestamp() - start;
        if (failureStatus.test(response.status())) {
            circuitBreaker.onError(duration, circuitBreaker.getTimestampUnit(),
                    new FailureStatusException(response.status()));
        } else {
            circuitBreaker.onSuccess(duration, circuitBreaker.getTimestampUnit());
        }
        return response;
    }

    /** Recorded by the breaker for responses counted as failures; never thrown to callers. */
    public static final class FailureStatusException extends RuntimeException {
        private final transient HttpStatus status;

        FailureStatusException(HttpStatus status) {
            super("HTTP " + status.value(), null, false, false);
            this.status = status;
        }

        public HttpStatus status() {
            return status;
        }
    }

    public static final class Builder {
        private CircuitBreaker circuitBreaker;
        private Bulkhead bulkhead;
        private RateLimiter rateLimiter;
        private Predicate<HttpStatus> failureStatus = HttpStatus::is5xxServerError;

        private Builder() {
        }

        public Builder circuitBreaker(CircuitBreaker circuitBreaker) {
            this.circuitBreaker = Objects.requireNonNull(circuitBreaker, "circuitBreaker");
            return this;
        }

        public Builder bulkhead(Bulkhead bulkhead) {
            this.bulkhead = Objects.requireNonNull(bulkhead, "bulkhead");
            return this;
        }

        public Builder rateLimiter(RateLimiter rateLimiter) {
            this.rateLimiter = Objects.requireNonNull(rateLimiter, "rateLimiter");
            return this;
        }

        /** Which response statuses the circuit breaker counts as failures (default: 5xx). */
        public Builder failureStatus(Predicate<HttpStatus> failureStatus) {
            this.failureStatus = Objects.requireNonNull(failureStatus, "failureStatus");
            return this;
        }

        public Resilience4jInterceptor build() {
            if (circuitBreaker == null && bulkhead == null && rateLimiter == null) {
                throw new IllegalStateException("Configure at least one Resilience4j component");
            }
            return new Resilience4jInterceptor(this);
        }
    }
}

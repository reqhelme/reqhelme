package io.github.reqhelme.client.internal;

import io.github.reqhelme.client.auth.AuthContext;
import io.github.reqhelme.client.auth.AuthProvider;
import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.client.http.ClientResponse;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.resilience.CircuitBreaker;
import io.github.reqhelme.client.resilience.CircuitBreakerOpenException;
import io.github.reqhelme.client.resilience.RateLimitedException;
import io.github.reqhelme.client.resilience.RateLimiter;
import io.github.reqhelme.client.resilience.RetryBudget;
import io.github.reqhelme.client.resilience.RetryPolicy;
import io.github.reqhelme.core.CancellationReason;
import io.github.reqhelme.core.Deadline;
import io.github.reqhelme.core.ExecutionContext;
import io.github.reqhelme.core.Registration;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.AdmissionRejectedException;
import io.github.reqhelme.core.exception.ReqHelmeException;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import io.github.reqhelme.core.exception.TimeoutKind;
import io.github.reqhelme.core.exception.TransportException;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * Physical attempts of one logical request: rate limit, circuit breaker, send, retry decision.
 * Runs below the interceptors, so interceptors see one logical exchange.
 */
final class Attempts {

    @FunctionalInterface
    interface Sender {
        ClientResponse send(ClientRequest request) throws IOException;
    }

    private static final int DRAIN_LIMIT = 64 * 1024;

    private Attempts() {
    }

    static ClientResponse execute(ClientRequest request, ExecutionContext context, RetryPolicy retry,
                                  RetryBudget budget, boolean explicitlyIdempotent, BreakerRegistry breakers,
                                  RateLimiter rateLimiter, AuthProvider auth, Sender sender) throws IOException {
        boolean replaySafe = explicitlyIdempotent || request.method().isIdempotent()
                || request.headers().contains(HttpHeaders.IDEMPOTENCY_KEY);
        boolean useBudget = retry.enabled() && budget != null && budget.enabled() && retry.budgetRatio() > 0.0;
        if (useBudget) {
            budget.onRequest();
        }
        AuthContext authContext = auth == null ? null : new DefaultAuthContext(context, request.uri());
        boolean authReplayed = false;
        int attempt = 0;
        while (true) {
            context.nextAttempt();
            attempt++;
            context.checkActive();
            acquireRateLimit(context, rateLimiter);
            CircuitBreaker breaker = breakers == null ? null : breakers.forUri(request.uri());
            if (breaker != null && !breaker.tryAcquire()) {
                throw new CircuitBreakerOpenException(breaker.name(), context.requestId());
            }
            long start = context.clock().nanoTime();
            if (retry.attemptTimeout() != null) {
                context.attemptDeadline(Deadline.after(retry.attemptTimeout(), context.clock()));
            }
            ClientResponse response;
            ClientRequest sent = request;
            try {
                if (auth != null) {
                    ClientRequest.Builder authenticated = request.mutate();
                    auth.apply(authenticated, authContext);
                    sent = authenticated.build();
                }
                response = sender.send(sent);
            } catch (IOException | RuntimeException e) {
                recordFailure(breaker, context, e, context.clock().nanoTime() - start);
                if (shouldRetry(e, context, retry, attempt, replaySafe, request)
                        && (!useBudget || budget.tryRetry())
                        && backoff(context, retry, attempt + 1, null)) {
                    continue;
                }
                throw e;
            } finally {
                context.attemptDeadline(null);
            }
            int status = response.status().value();
            if (breaker != null) {
                long duration = context.clock().nanoTime() - start;
                if (status >= 500) {
                    breaker.onFailure(duration);
                } else {
                    breaker.onSuccess(duration);
                }
            }
            if (status == 401 && auth != null && !authReplayed && request.body().repeatable()
                    && auth.onUnauthorized(sent, authContext)) {
                authReplayed = true;
                attempt--;
                discard(response);
                continue;
            }
            if (attempt < retry.maxAttempts() && retry.retryStatuses().contains(status) && replaySafe
                    && request.body().repeatable()) {
                Duration delay = delay(retry, attempt + 1, response.headers());
                if (delay != null && fits(context, delay) && (!useBudget || budget.tryRetry())) {
                    discard(response);
                    sleep(context, delay.toNanos());
                    continue;
                }
            }
            return response;
        }
    }

    private record DefaultAuthContext(ExecutionContext context, URI uri) implements AuthContext {
        @Override
        public String requestId() {
            return context.requestId();
        }

        @Override
        public Deadline deadline() {
            return context.deadline();
        }
    }

    private static void acquireRateLimit(ExecutionContext context, RateLimiter limiter) {
        if (limiter == null) {
            return;
        }
        long wait = limiter.reserve(context.deadline().remainingNanos());
        if (wait < 0) {
            throw new RateLimitedException(context.requestId());
        }
        if (wait > 0) {
            try {
                sleep(context, wait);
            } catch (RuntimeException e) {
                limiter.release();
                throw e;
            }
        }
    }

    private static void recordFailure(CircuitBreaker breaker, ExecutionContext context, Throwable failure,
                                      long durationNanos) {
        if (breaker == null) {
            return;
        }
        CancellationReason reason = context.cancellation().reason();
        if (reason != null && reason != CancellationReason.DEADLINE) {
            breaker.onIgnored();
            return;
        }
        ReqHelmeException normalized = find(failure);
        boolean downstream = reason == CancellationReason.DEADLINE
                || normalized instanceof TransportException
                || normalized instanceof ReqHelmeTimeoutException
                || (normalized == null && failure instanceof IOException);
        if (downstream) {
            breaker.onFailure(durationNanos);
        } else {
            breaker.onIgnored();
        }
    }

    private static boolean shouldRetry(Throwable failure, ExecutionContext context, RetryPolicy retry, int attempt,
                                       boolean replaySafe, ClientRequest request) {
        if (attempt >= retry.maxAttempts() || context.cancellation().isCancelled() || context.deadline().isExpired()
                || !request.body().repeatable()) {
            return false;
        }
        ReqHelmeException normalized = find(failure);
        if (normalized == null) {
            return failure instanceof IOException && replaySafe;
        }
        if (normalized instanceof CircuitBreakerOpenException || normalized instanceof RateLimitedException
                || normalized instanceof AdmissionRejectedException) {
            return false;
        }
        if (normalized instanceof ReqHelmeTimeoutException timeout && timeout.getKind() == TimeoutKind.TOTAL) {
            return false;
        }
        if (normalized.getRemoteOutcome() == RemoteOutcome.NOT_SENT
                && (normalized instanceof TransportException || normalized instanceof ReqHelmeTimeoutException)) {
            return true;
        }
        return replaySafe && (normalized instanceof TransportException || normalized instanceof ReqHelmeTimeoutException);
    }

    private static boolean backoff(ExecutionContext context, RetryPolicy retry, int nextAttempt, HttpHeaders headers) {
        Duration delay = delay(retry, nextAttempt, headers);
        if (delay == null || !fits(context, delay)) {
            return false;
        }
        sleep(context, delay.toNanos());
        return true;
    }

    /** Backoff with jitter, or the server's Retry-After when allowed; {@code null} means stop. */
    static Duration delay(RetryPolicy retry, int nextAttempt, HttpHeaders headers) {
        Duration base = retry.baseDelay(nextAttempt);
        double factor = 1.0 + retry.jitter() * (ThreadLocalRandom.current().nextDouble() * 2.0 - 1.0);
        Duration delay = Duration.ofNanos((long) (base.toNanos() * factor));
        if (retry.honorRetryAfter() && headers != null) {
            Duration retryAfter = parseRetryAfter(headers.getFirst(HttpHeaders.RETRY_AFTER));
            if (retryAfter != null) {
                if (retryAfter.compareTo(retry.maxRetryAfter()) > 0) {
                    return null;
                }
                if (retryAfter.compareTo(delay) > 0) {
                    delay = retryAfter;
                }
            }
        }
        return delay;
    }

    static Duration parseRetryAfter(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        try {
            long seconds = Long.parseLong(trimmed);
            return seconds < 0 ? null : Duration.ofSeconds(seconds);
        } catch (NumberFormatException notSeconds) {
            try {
                ZonedDateTime at = ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME);
                Duration until = Duration.between(ZonedDateTime.now(at.getZone()), at);
                return until.isNegative() ? Duration.ZERO : until;
            } catch (DateTimeParseException notDate) {
                return null;
            }
        }
    }

    private static boolean fits(ExecutionContext context, Duration delay) {
        return delay.toNanos() < context.deadline().remainingNanos();
    }

    /** Waits, waking up immediately on cancellation or deadline. */
    private static void sleep(ExecutionContext context, long nanos) {
        CountDownLatch wake = new CountDownLatch(1);
        Registration registration = context.cancellation().onCancel(wake::countDown);
        try {
            wake.await(Math.min(nanos, context.deadline().remainingNanos()), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            context.cancellation().cancel(CancellationReason.INTERRUPTED);
        } finally {
            registration.unregister();
        }
        context.checkActive();
    }

    private static void discard(ClientResponse response) {
        try {
            response.body().readNBytes(DRAIN_LIMIT);
        } catch (IOException | RuntimeException ignored) {
            // closed below either way
        } finally {
            response.close();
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
}

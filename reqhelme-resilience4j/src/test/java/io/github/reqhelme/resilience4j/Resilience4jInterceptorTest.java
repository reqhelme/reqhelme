package io.github.reqhelme.resilience4j;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.error.HttpServerErrorException;
import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.test.MockHttp;
import io.github.reqhelme.test.MockResponse;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RateLimiterConfig;
import io.github.resilience4j.ratelimiter.RequestNotPermitted;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class Resilience4jInterceptorTest {

    private static final String BASE = "http://payments";

    @Test
    void breakerOpensOnServerErrorsAndStopsSending() {
        MockHttp mock = MockHttp.create();
        mock.on(HttpMethod.GET, "/pay").respond(MockResponse.text(503, "down"));
        CircuitBreaker breaker = CircuitBreaker.of("payments", CircuitBreakerConfig.custom()
                .minimumNumberOfCalls(2).slidingWindowSize(2).failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofMinutes(1)).build());
        try (ReqHelmeClient client = ReqHelmeClient.builder().transport(mock).baseUrl(BASE)
                .requestInterceptor(Resilience4jInterceptor.builder().circuitBreaker(breaker).build()).build()) {
            for (int i = 0; i < 2; i++) {
                assertThatThrownBy(() -> client.get().uri("/pay").retrieve().body(String.class))
                        .isInstanceOf(HttpServerErrorException.class);
            }
            assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
            assertThatThrownBy(() -> client.get().uri("/pay").retrieve().body(String.class))
                    .isInstanceOf(CallNotPermittedException.class);
        }
        mock.verify(HttpMethod.GET, "/pay").times(2);
    }

    @Test
    void successesKeepTheBreakerClosed() {
        MockHttp mock = MockHttp.create();
        mock.on(HttpMethod.GET, "/ok").respond(MockResponse.text(200, "ok"));
        CircuitBreaker breaker = CircuitBreaker.ofDefaults("ok");
        try (ReqHelmeClient client = ReqHelmeClient.builder().transport(mock).baseUrl(BASE)
                .requestInterceptor(Resilience4jInterceptor.builder().circuitBreaker(breaker).build()).build()) {
            for (int i = 0; i < 5; i++) {
                client.get().uri("/ok").retrieve().body(String.class);
            }
        }
        assertThat(breaker.getMetrics().getNumberOfSuccessfulCalls()).isEqualTo(5);
    }

    @Test
    void fullBulkheadRejectsWithoutSending() throws Exception {
        MockHttp mock = MockHttp.create();
        mock.on(HttpMethod.GET, "/slow").respond(MockResponse.text(200, "ok").delay(Duration.ofMillis(500)));
        Bulkhead bulkhead = Bulkhead.of("payments", BulkheadConfig.custom()
                .maxConcurrentCalls(1).maxWaitDuration(Duration.ZERO).build());
        try (ReqHelmeClient client = ReqHelmeClient.builder().transport(mock).baseUrl(BASE)
                .requestInterceptor(Resilience4jInterceptor.builder().bulkhead(bulkhead).build()).build()) {
            CompletableFuture<String> first = client.get().uri("/slow").retrieve().bodyAsync(String.class);
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (bulkhead.getMetrics().getAvailableConcurrentCalls() > 0 && System.nanoTime() < until) {
                Thread.sleep(5);
            }
            assertThatThrownBy(() -> client.get().uri("/slow").retrieve().body(String.class))
                    .isInstanceOf(BulkheadFullException.class);
            assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo("ok");
        }
        assertThat(bulkhead.getMetrics().getAvailableConcurrentCalls()).isEqualTo(1);
    }

    @Test
    void rateLimiterRejectsBeyondItsPermits() {
        MockHttp mock = MockHttp.create();
        mock.on(HttpMethod.GET, "/ok").respond(MockResponse.text(200, "ok"));
        RateLimiter limiter = RateLimiter.of("payments", RateLimiterConfig.custom()
                .limitForPeriod(1).limitRefreshPeriod(Duration.ofMinutes(1)).timeoutDuration(Duration.ZERO).build());
        try (ReqHelmeClient client = ReqHelmeClient.builder().transport(mock).baseUrl(BASE)
                .requestInterceptor(Resilience4jInterceptor.builder().rateLimiter(limiter).build()).build()) {
            client.get().uri("/ok").retrieve().body(String.class);
            assertThatThrownBy(() -> client.get().uri("/ok").retrieve().body(String.class))
                    .isInstanceOf(RequestNotPermitted.class);
        }
        mock.verify(HttpMethod.GET, "/ok").times(1);
    }
}

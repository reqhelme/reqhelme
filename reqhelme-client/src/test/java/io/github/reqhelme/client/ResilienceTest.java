package io.github.reqhelme.client;

import io.github.reqhelme.client.error.HttpServerErrorException;
import io.github.reqhelme.client.observe.RequestSummary;
import io.github.reqhelme.client.resilience.CircuitBreakerOpenException;
import io.github.reqhelme.client.resilience.CircuitBreakerPolicy;
import io.github.reqhelme.client.resilience.RateLimitPolicy;
import io.github.reqhelme.client.resilience.RateLimitedException;
import io.github.reqhelme.client.resilience.RetryPolicy;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import io.github.reqhelme.core.exception.TransportException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResilienceTest {

    private static final RetryPolicy FAST_RETRY = RetryPolicy.defaults()
            .backoff(Duration.ofMillis(10), 2.0, Duration.ofMillis(50)).jitter(0);

    private LoopbackServer server;
    private final AtomicInteger calls = new AtomicInteger();
    private final List<RequestSummary> summaries = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        server = new LoopbackServer();
        server.on("/flaky", exchange -> {
            int n = calls.incrementAndGet();
            LoopbackServer.respond(exchange, n < 3 ? 503 : 200, "text/plain", n < 3 ? "busy" : "ok");
        });
        server.on("/down", exchange -> {
            calls.incrementAndGet();
            LoopbackServer.respond(exchange, 503, "text/plain", "down");
        });
        server.on("/retry-after", exchange -> {
            calls.incrementAndGet();
            exchange.getResponseHeaders().set("Retry-After", "120");
            LoopbackServer.respond(exchange, 503, "text/plain", "later");
        });
        server.respond("/ok", 200, "text/plain", "ok");
        server.on("/slow", LoopbackServer.delayedHeaders(2_000, "late"));
    }

    @AfterEach
    void tearDown() {
        server.close();
    }

    private ReqHelmeClient.Builder builder() {
        return ReqHelmeClient.builder().baseUrl(server.baseUrl()).observer(summaries::add);
    }

    @Test
    void retriesAreOffByDefault() {
        try (ReqHelmeClient client = builder().build()) {
            assertThatThrownBy(() -> client.get().uri("/flaky").retrieve().body(String.class))
                    .isInstanceOf(HttpServerErrorException.class);
        }
        assertThat(calls).hasValue(1);
    }

    @Test
    void retriesIdempotentRequestsUntilSuccess() {
        try (ReqHelmeClient client = builder().retry(FAST_RETRY).build()) {
            assertThat(client.get().uri("/flaky").retrieve().body(String.class)).isEqualTo("ok");
        }
        assertThat(calls).hasValue(3);
        assertThat(summaries.getFirst().attempts()).isEqualTo(3);
    }

    @Test
    void exhaustedRetriesSurfaceTheLastResponse() {
        try (ReqHelmeClient client = builder().retry(FAST_RETRY).build()) {
            assertThatThrownBy(() -> client.get().uri("/down").retrieve().body(String.class))
                    .isInstanceOf(HttpServerErrorException.class);
        }
        assertThat(calls).hasValue(3);
    }

    @Test
    void exceptionMappersSeeTheAttemptCount() {
        try (ReqHelmeClient client = builder().retry(FAST_RETRY)
                .exceptionHandler(HttpServerErrorException.class,
                        (e, context) -> new IllegalStateException("attempts=" + context.attempts(), e))
                .build()) {
            assertThatThrownBy(() -> client.get().uri("/down").retrieve().body(String.class))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("attempts=3");
        }
    }

    @Test
    void postIsNotRetriedUnlessMarkedIdempotent() {
        try (ReqHelmeClient client = builder().retry(FAST_RETRY).build()) {
            assertThatThrownBy(() -> client.post().uri("/down").body("x").retrieve().body(String.class))
                    .isInstanceOf(HttpServerErrorException.class);
            assertThat(calls).hasValue(1);

            calls.set(0);
            assertThat(client.post().uri("/flaky").body("x").idempotent().retrieve().body(String.class))
                    .isEqualTo("ok");
            assertThat(calls).hasValue(3);

            calls.set(0);
            assertThat(client.post().uri("/flaky").header("Idempotency-Key", "k-1").body("x")
                    .retrieve().body(String.class)).isEqualTo("ok");
            assertThat(calls).hasValue(3);
        }
    }

    @Test
    void retryAfterBeyondTheLimitStopsRetrying() {
        try (ReqHelmeClient client = builder().retry(FAST_RETRY).build()) {
            assertThatThrownBy(() -> client.get().uri("/retry-after").retrieve().body(String.class))
                    .isInstanceOf(HttpServerErrorException.class);
        }
        assertThat(calls).hasValue(1);
    }

    @Test
    void backoffNeverExtendsTheDeadline() {
        RetryPolicy slowBackoff = RetryPolicy.defaults().backoff(Duration.ofSeconds(5), 1.0, Duration.ofSeconds(5));
        long start = System.nanoTime();
        try (ReqHelmeClient client = builder().retry(slowBackoff).timeout(Duration.ofSeconds(1)).build()) {
            assertThatThrownBy(() -> client.get().uri("/down").retrieve().body(String.class))
                    .isInstanceOf(HttpServerErrorException.class);
        }
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
        assertThat(calls).hasValue(1);
    }

    @Test
    void connectFailuresAreRetriedEvenForPost() throws IOException {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        try (ReqHelmeClient client = builder().retry(FAST_RETRY).build()) {
            assertThatThrownBy(() -> client.post().uri("http://127.0.0.1:" + port + "/x").body("x")
                    .retrieve().body(String.class))
                    .isInstanceOf(TransportException.class);
        }
        assertThat(summaries.getFirst().attempts()).isEqualTo(3);
    }

    @Test
    void breakerOpensAndRejectsWithoutSending() {
        CircuitBreakerPolicy policy = CircuitBreakerPolicy.defaults().window(4, 4).openDuration(Duration.ofMinutes(1));
        try (ReqHelmeClient client = builder().circuitBreaker(policy).build()) {
            for (int i = 0; i < 4; i++) {
                assertThatThrownBy(() -> client.get().uri("/down").retrieve().body(String.class))
                        .isInstanceOf(HttpServerErrorException.class);
            }
            assertThatThrownBy(() -> client.get().uri("/ok").retrieve().body(String.class))
                    .isInstanceOf(CircuitBreakerOpenException.class);
        }
        assertThat(calls).hasValue(4);
    }

    @Test
    void clientErrorsDoNotOpenTheBreaker() {
        server.respond("/missing", 404, "text/plain", "no");
        CircuitBreakerPolicy policy = CircuitBreakerPolicy.defaults().window(4, 4);
        try (ReqHelmeClient client = builder().circuitBreaker(policy).build()) {
            for (int i = 0; i < 6; i++) {
                client.get().uri("/missing").retrieve().acceptStatus(404).toBodilessEntity();
            }
            assertThat(client.get().uri("/ok").retrieve().body(String.class)).isEqualTo("ok");
        }
    }

    @Test
    void rateLimitRejectsWhenNoPermitFitsTheDeadline() {
        try (ReqHelmeClient client = builder().rateLimit(RateLimitPolicy.of(1, Duration.ofMinutes(1))).build()) {
            client.get().uri("/ok").retrieve().body(String.class);
            assertThatThrownBy(() -> client.get().uri("/ok").timeout(Duration.ofMillis(200))
                    .retrieve().body(String.class))
                    .isInstanceOf(RateLimitedException.class);
        }
    }

    @Test
    void fallbackReceivesTheOriginalFailure() {
        try (ReqHelmeClient client = builder().build()) {
            String value = client.get().uri("/down").retrieve()
                    .bodyOrElse(String.class, failure -> "fallback:" + failure.getClass().getSimpleName());
            assertThat(value).isEqualTo("fallback:HttpServerErrorException");
            assertThat(client.get().uri("/down").retrieve().bodyOrDefault(String.class, "default"))
                    .isEqualTo("default");
        }
    }

    @Test
    void recoveryBudgetIsReservedInsideTheTotalDeadline() {
        long start = System.nanoTime();
        try (ReqHelmeClient client = builder().timeout(Duration.ofMillis(1500)).build()) {
            String value = client.get().uri("/slow").recoveryBudget(Duration.ofMillis(700)).retrieve()
                    .bodyOrElse(String.class, failure -> {
                        assertThat(failure).isInstanceOf(ReqHelmeTimeoutException.class);
                        return "recovered";
                    });
            assertThat(value).isEqualTo("recovered");
        }
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(1500));
    }

    @Test
    void fallbackThatOverrunsTheTotalDeadlineIsDiscarded() {
        try (ReqHelmeClient client = builder().timeout(Duration.ofMillis(500)).build()) {
            assertThatThrownBy(() -> client.get().uri("/slow").recoveryBudget(Duration.ofMillis(100)).retrieve()
                    .bodyOrElse(String.class, failure -> {
                        LoopbackServer.sleep(400);
                        return "too late";
                    }))
                    .isInstanceOf(ReqHelmeTimeoutException.class);
        }
    }

    @Test
    void cancellationIsNeverRecovered() throws Exception {
        try (ReqHelmeClient client = builder().build()) {
            CompletableFuture<String> future = client.get().uri("/slow").retrieve()
                    .bodyAsyncOrElse(String.class, failure -> "fallback");
            Thread.sleep(200);
            future.cancel(true);
            assertThat(future.isCancelled()).isTrue();

            String recovered = client.get().uri("/slow").timeout(Duration.ofMillis(200)).retrieve()
                    .bodyAsyncOrElse(String.class, failure -> "fallback").get(5, TimeUnit.SECONDS);
            assertThat(recovered).isEqualTo("fallback");
        }
    }
}

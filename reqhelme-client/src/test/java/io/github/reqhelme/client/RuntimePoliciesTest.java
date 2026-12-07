package io.github.reqhelme.client;

import io.github.reqhelme.client.error.HttpServerErrorException;
import io.github.reqhelme.client.resilience.RateLimitPolicy;
import io.github.reqhelme.client.resilience.RateLimitedException;
import io.github.reqhelme.client.resilience.RetryPolicy;
import io.github.reqhelme.client.resilience.RuntimePolicies;
import io.github.reqhelme.core.exception.AdmissionRejectedException;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RuntimePoliciesTest {

    private static final RetryPolicy FAST_RETRY = RetryPolicy.defaults()
            .backoff(Duration.ofMillis(10), 2.0, Duration.ofMillis(50)).jitter(0);

    private LoopbackServer server;
    private final AtomicInteger downCalls = new AtomicInteger();
    private final RuntimePolicies policies = RuntimePolicies.create();

    @BeforeEach
    void setUp() throws IOException {
        server = new LoopbackServer();
        server.respond("/ok", 200, "text/plain", "ok");
        server.on("/slow", LoopbackServer.delayedHeaders(1_000, "late"));
        server.on("/down", exchange -> {
            downCalls.incrementAndGet();
            LoopbackServer.respond(exchange, 503, "text/plain", "down");
        });
    }

    @AfterEach
    void tearDown() {
        server.close();
    }

    private ReqHelmeClient client() {
        return ReqHelmeClient.builder().baseUrl(server.baseUrl()).timeout(Duration.ofSeconds(5))
                .maxQueuedRequests(0).runtimePolicies(policies).build();
    }

    @Test
    void timeoutCanBeShortenedAndRestored() {
        try (ReqHelmeClient client = client()) {
            policies.update(p -> p.timeout(Duration.ofMillis(200)));
            assertThatThrownBy(() -> client.get().uri("/slow").retrieve().body(String.class))
                    .isInstanceOf(ReqHelmeTimeoutException.class);
            policies.reset();
            assertThat(client.get().uri("/slow").retrieve().body(String.class)).isEqualTo("late");
        }
    }

    @Test
    void retriesCanBeTurnedOnAndOff() {
        try (ReqHelmeClient client = client()) {
            policies.update(p -> p.retry(FAST_RETRY));
            assertThatThrownBy(() -> client.get().uri("/down").retrieve().body(String.class))
                    .isInstanceOf(HttpServerErrorException.class);
            assertThat(downCalls).hasValue(3);

            downCalls.set(0);
            policies.update(p -> p.retry(RetryPolicy.NONE));
            assertThatThrownBy(() -> client.get().uri("/down").retrieve().body(String.class))
                    .isInstanceOf(HttpServerErrorException.class);
            assertThat(downCalls).hasValue(1);
        }
    }

    @Test
    void rateLimitCanBeAddedAndRemoved() {
        try (ReqHelmeClient client = client()) {
            policies.update(p -> p.timeout(Duration.ofMillis(300)).rateLimit(RateLimitPolicy.of(1, Duration.ofSeconds(30))));
            assertThat(client.get().uri("/ok").retrieve().body(String.class)).isEqualTo("ok");
            assertThatThrownBy(() -> client.get().uri("/ok").retrieve().body(String.class))
                    .isInstanceOf(RateLimitedException.class);
            policies.update(p -> p.noRateLimit());
            assertThat(client.get().uri("/ok").retrieve().body(String.class)).isEqualTo("ok");
        }
    }

    @Test
    void concurrencyLimitChangesImmediately() throws Exception {
        try (ReqHelmeClient client = client()) {
            policies.update(p -> p.maxConcurrentRequests(1));
            CompletableFuture<String> busy = client.get().uri("/slow").retrieve().bodyAsync(String.class);
            Thread.sleep(200);
            assertThatThrownBy(() -> client.get().uri("/ok").retrieve().body(String.class))
                    .isInstanceOf(AdmissionRejectedException.class);
            assertThat(busy.get(5, TimeUnit.SECONDS)).isEqualTo("late");
            policies.reset();
            assertThat(client.get().uri("/ok").retrieve().body(String.class)).isEqualTo("ok");
        }
    }

    @Test
    void listenersSeeEveryPublishedChangeAndInvalidUpdatesAreNotPublished() {
        List<RuntimePolicies.Snapshot> seen = new CopyOnWriteArrayList<>();
        policies.addListener((previous, current) -> seen.add(current));

        policies.update(p -> p.timeout(Duration.ofSeconds(2)));
        assertThatThrownBy(() -> policies.update(p -> p.timeout(Duration.ofSeconds(1)).maxConcurrentRequests(0)))
                .isInstanceOf(IllegalArgumentException.class);
        policies.reset();

        assertThat(seen).hasSize(2);
        assertThat(seen.get(0).version()).isEqualTo(1);
        assertThat(seen.get(0).timeout()).isEqualTo(Duration.ofSeconds(2));
        assertThat(seen.get(1).isEmpty()).isTrue();
        assertThat(policies.current().version()).isEqualTo(2);
    }
}

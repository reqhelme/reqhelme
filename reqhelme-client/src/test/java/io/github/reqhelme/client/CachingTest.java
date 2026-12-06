package io.github.reqhelme.client;

import io.github.reqhelme.client.cache.CacheFallbackTrigger;
import io.github.reqhelme.client.cache.InMemoryResponseCache;
import io.github.reqhelme.client.observe.RequestSummary;
import io.github.reqhelme.core.exception.ReqHelmeConfigurationException;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CachingTest {

    private LoopbackServer server;
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicBoolean slow = new AtomicBoolean();
    private final List<RequestSummary> summaries = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        server = new LoopbackServer();
        server.on("/rates", exchange -> {
            int n = calls.incrementAndGet();
            if (slow.get()) {
                LoopbackServer.sleep(3_000);
            }
            LoopbackServer.respond(exchange, 200, "text/plain", "v" + n);
        });
        server.on("/tenant", exchange -> {
            calls.incrementAndGet();
            LoopbackServer.respond(exchange, 200, "text/plain",
                    String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
        });
        server.on("/no-store", exchange -> {
            calls.incrementAndGet();
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            LoopbackServer.respond(exchange, 200, "text/plain", "secret");
        });
        server.on("/shared", exchange -> {
            calls.incrementAndGet();
            LoopbackServer.sleep(400);
            LoopbackServer.respond(exchange, 200, "text/plain", "shared");
        });
    }

    @AfterEach
    void tearDown() {
        server.close();
    }

    private ReqHelmeClient client() {
        return ReqHelmeClient.builder().baseUrl(server.baseUrl()).observer(summaries::add).build();
    }

    @Test
    void cacheFirstServesFreshEntriesWithoutNetwork() {
        try (ReqHelmeClient client = client()) {
            assertThat(client.get().uri("/rates").cache(Duration.ofMinutes(1)).retrieve().body(String.class))
                    .isEqualTo("v1");
            assertThat(client.get().uri("/rates").cache(Duration.ofMinutes(1)).retrieve().body(String.class))
                    .isEqualTo("v1");
            assertThat(client.get().uri("/rates").retrieve().body(String.class)).isEqualTo("v2");
        }
        assertThat(calls).hasValue(2);
        assertThat(summaries.get(1).source()).isEqualTo(RequestSummary.Source.CACHE);
        assertThat(summaries.get(1).attempts()).isZero();
    }

    @Test
    void expiredEntriesAreNotServed() throws Exception {
        try (ReqHelmeClient client = client()) {
            client.get().uri("/rates").cache(Duration.ofMillis(200)).retrieve().body(String.class);
            Thread.sleep(300);
            assertThat(client.get().uri("/rates").cache(Duration.ofMillis(200)).retrieve().body(String.class))
                    .isEqualTo("v2");
        }
    }

    @Test
    void fallbackServesPreviousResponseOnTimeoutAndReportsRecovery() {
        try (ReqHelmeClient client = client()) {
            assertThat(client.get().uri("/rates").cacheFallback(Duration.ofMinutes(10)).retrieve().body(String.class))
                    .isEqualTo("v1");
            slow.set(true);
            long start = System.nanoTime();
            String value = client.get().uri("/rates").timeout(Duration.ofMillis(300))
                    .cacheFallback(Duration.ofMinutes(10)).retrieve().body(String.class);
            assertThat(value).isEqualTo("v1");
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
        }
        RequestSummary recovered = summaries.getLast();
        assertThat(recovered.outcome()).isEqualTo(RequestSummary.Outcome.RECOVERED);
        assertThat(recovered.source()).isEqualTo(RequestSummary.Source.CACHE_FALLBACK);
        assertThat(recovered.failure().type()).contains("ReqHelmeTimeoutException");
    }

    @Test
    void fallbackNeverServesEntriesOlderThanMaxAgeAndNeverRenewsThem() throws Exception {
        try (ReqHelmeClient client = client()) {
            client.get().uri("/rates").cacheFallback(Duration.ofMillis(500)).retrieve().body(String.class);
            slow.set(true);
            assertThat(client.get().uri("/rates").timeout(Duration.ofMillis(200))
                    .cacheFallback(Duration.ofMillis(500)).retrieve().body(String.class)).isEqualTo("v1");
            Thread.sleep(400);
            assertThatThrownBy(() -> client.get().uri("/rates").timeout(Duration.ofMillis(200))
                    .cacheFallback(Duration.ofMillis(500)).retrieve().body(String.class))
                    .isInstanceOf(ReqHelmeTimeoutException.class);
        }
    }

    @Test
    void fallbackWithoutStoredResponseFailsNormally() {
        slow.set(true);
        try (ReqHelmeClient client = client()) {
            assertThatThrownBy(() -> client.get().uri("/rates").timeout(Duration.ofMillis(200))
                    .cacheFallback(Duration.ofMinutes(1)).retrieve().body(String.class))
                    .isInstanceOf(ReqHelmeTimeoutException.class);
        }
    }

    @Test
    void asyncFallbackAtDeadline() throws Exception {
        try (ReqHelmeClient client = client()) {
            client.get().uri("/rates").cacheFallback(Duration.ofMinutes(1)).retrieve().body(String.class);
            slow.set(true);
            String value = client.get().uri("/rates").timeout(Duration.ofMillis(300))
                    .cacheFallback(Duration.ofMinutes(1)).retrieve().bodyAsync(String.class).get(5, TimeUnit.SECONDS);
            assertThat(value).isEqualTo("v1");
        }
    }

    @Test
    void identitiesAndPartitionsNeverShareEntries() {
        try (ReqHelmeClient client = client()) {
            String alice = client.get().uri("/tenant").header("Authorization", "Bearer alice")
                    .cache(Duration.ofMinutes(1)).retrieve().body(String.class);
            String bob = client.get().uri("/tenant").header("Authorization", "Bearer bob")
                    .cache(Duration.ofMinutes(1)).retrieve().body(String.class);
            assertThat(alice).isEqualTo("Bearer alice");
            assertThat(bob).isEqualTo("Bearer bob");

            String tenantA = client.get().uri("/rates").cachePartition("tenant-a").cache(Duration.ofMinutes(1))
                    .retrieve().body(String.class);
            String tenantB = client.get().uri("/rates").cachePartition("tenant-b").cache(Duration.ofMinutes(1))
                    .retrieve().body(String.class);
            assertThat(tenantB).isNotEqualTo(tenantA);
            assertThat(client.get().uri("/rates").cachePartition("tenant-a").cache(Duration.ofMinutes(1))
                    .retrieve().body(String.class)).isEqualTo(tenantA);
        }
    }

    @Test
    void noStoreResponsesAreNotCached() {
        try (ReqHelmeClient client = client()) {
            client.get().uri("/no-store").cache(Duration.ofMinutes(1)).retrieve().body(String.class);
            client.get().uri("/no-store").cache(Duration.ofMinutes(1)).retrieve().body(String.class);
        }
        assertThat(calls).hasValue(2);
    }

    @Test
    void cachingIsGetOnly() {
        try (ReqHelmeClient client = client()) {
            assertThatThrownBy(() -> client.post().uri("/rates").cache(Duration.ofMinutes(1)))
                    .isInstanceOf(ReqHelmeConfigurationException.class);
            assertThatThrownBy(() -> client.put().uri("/rates").cacheFallback(Duration.ofMinutes(1)))
                    .isInstanceOf(ReqHelmeConfigurationException.class);
            assertThatThrownBy(() -> client.delete().uri("/rates").deduplicate())
                    .isInstanceOf(ReqHelmeConfigurationException.class);
        }
    }

    @Test
    void gatewayErrorFallbackIsOptIn() {
        AtomicInteger gatewayCalls = new AtomicInteger();
        server.on("/gateway", exchange -> {
            int n = gatewayCalls.incrementAndGet();
            LoopbackServer.respond(exchange, n == 1 ? 200 : 503, "text/plain", n == 1 ? "good" : "down");
        });
        try (ReqHelmeClient client = client()) {
            client.get().uri("/gateway").cacheFallback(Duration.ofMinutes(1), CacheFallbackTrigger.GATEWAY_ERROR)
                    .retrieve().body(String.class);
            assertThat(client.get().uri("/gateway")
                    .cacheFallback(Duration.ofMinutes(1), CacheFallbackTrigger.GATEWAY_ERROR)
                    .retrieve().body(String.class)).isEqualTo("good");
        }
    }

    @Test
    void customCacheProvider() {
        InMemoryResponseCache cache = new InMemoryResponseCache(10);
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl()).responseCache(cache).build()) {
            client.get().uri("/rates").cache(Duration.ofMinutes(1)).retrieve().body(String.class);
        }
        assertThat(cache.size()).isEqualTo(1);
    }

    @Test
    void concurrentIdenticalRequestsShareOneCall() throws Exception {
        try (ReqHelmeClient client = client()) {
            List<CompletableFuture<String>> results = new ArrayList<>();
            for (int i = 0; i < 50; i++) {
                results.add(client.get().uri("/shared").deduplicate().retrieve().bodyAsync(String.class));
            }
            for (CompletableFuture<String> result : results) {
                assertThat(result.get(5, TimeUnit.SECONDS)).isEqualTo("shared");
            }
        }
        assertThat(calls).hasValue(1);
    }

    @Test
    void deduplicatedWaitersKeepTheirOwnDeadlines() throws Exception {
        try (ReqHelmeClient client = client()) {
            CompletableFuture<String> patient = client.get().uri("/shared").deduplicate().retrieve()
                    .bodyAsync(String.class);
            Thread.sleep(50);
            assertThatThrownBy(() -> client.get().uri("/shared").timeout(Duration.ofMillis(100)).deduplicate()
                    .retrieve().body(String.class))
                    .isInstanceOf(ReqHelmeTimeoutException.class);
            assertThat(patient.get(5, TimeUnit.SECONDS)).isEqualTo("shared");
        }
        assertThat(calls).hasValue(1);
    }

    @Test
    void cancellingOneWaiterDoesNotCancelTheSharedCall() throws Exception {
        try (ReqHelmeClient client = client()) {
            CompletableFuture<String> first = client.get().uri("/shared").deduplicate().retrieve().bodyAsync(String.class);
            Thread.sleep(50);
            CompletableFuture<String> second = client.get().uri("/shared").deduplicate().retrieve().bodyAsync(String.class);
            first.cancel(true);
            assertThat(second.get(5, TimeUnit.SECONDS)).isEqualTo("shared");
        }
        assertThat(calls).hasValue(1);
    }
}

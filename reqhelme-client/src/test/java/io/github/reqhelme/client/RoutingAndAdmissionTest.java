package io.github.reqhelme.client;

import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.resilience.HedgePolicy;
import io.github.reqhelme.client.routing.Endpoint;
import io.github.reqhelme.client.routing.LoadBalancer;
import io.github.reqhelme.client.routing.ShadowTraffic;
import io.github.reqhelme.core.ConcurrencyLimiter;
import io.github.reqhelme.core.Deadline;
import io.github.reqhelme.core.ExecutionContext;
import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.RequestPriority;
import io.github.reqhelme.core.exception.ReqHelmeConfigurationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RoutingAndAdmissionTest {

    private static final String TEXT = "text/plain";

    private LoopbackServer a;
    private LoopbackServer b;

    @BeforeEach
    void setUp() throws IOException {
        a = new LoopbackServer();
        b = new LoopbackServer();
        a.respond("/who", 200, TEXT, "a");
        b.respond("/who", 200, TEXT, "b");
    }

    @AfterEach
    void tearDown() {
        a.close();
        b.close();
    }

    private static int closedPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    @Test
    void roundRobinAcrossWeightedEndpoints() {
        LoadBalancer orders = LoadBalancer.builder("orders")
                .endpoint(Endpoint.of(a.baseUrl(), 2))
                .endpoint(Endpoint.of(b.baseUrl(), 1))
                .build();
        List<String> seen = new CopyOnWriteArrayList<>();
        try (ReqHelmeClient client = ReqHelmeClient.builder().requestInterceptor(orders).build()) {
            for (int i = 0; i < 6; i++) {
                seen.add(client.get().uri("http://orders/who").retrieve().body(String.class));
            }
            assertThat(client.get().uri(a.url("/who")).retrieve().body(String.class)).isEqualTo("a");
        }
        assertThat(seen).filteredOn("a"::equals).hasSize(4);
        assertThat(seen).filteredOn("b"::equals).hasSize(2);
    }

    @Test
    void failsOverOnlyWhenNotSentAndEjectsDeadEndpoint() throws IOException {
        Endpoint dead = Endpoint.of("http://127.0.0.1:" + closedPort());
        LoadBalancer orders = LoadBalancer.builder("orders")
                .endpoint(dead)
                .endpoint(Endpoint.of(b.baseUrl()))
                .ejection(1, Duration.ofMinutes(1))
                .build();
        try (ReqHelmeClient client = ReqHelmeClient.builder().requestInterceptor(orders).build()) {
            for (int i = 0; i < 4; i++) {
                assertThat(client.get().uri("http://orders/who").retrieve().body(String.class)).isEqualTo("b");
            }
        }
        assertThat(orders.isEjected(dead)).isTrue();
    }

    @Test
    void backupTierIsUsedOnlyWhenPrimaryTierIsDown() throws IOException {
        Endpoint dead = Endpoint.of("http://127.0.0.1:" + closedPort(), 1, 0);
        LoadBalancer orders = LoadBalancer.builder("orders")
                .endpoint(dead)
                .endpoint(Endpoint.of(b.baseUrl(), 1, 1))
                .ejection(1, Duration.ofMinutes(1))
                .maxFailovers(1)
                .build();
        try (ReqHelmeClient client = ReqHelmeClient.builder().requestInterceptor(orders).build()) {
            assertThat(client.get().uri("http://orders/who").retrieve().body(String.class)).isEqualTo("b");
        }
    }

    @Test
    void discoveredEndpointsMustBeAllowed() {
        LoadBalancer orders = LoadBalancer.builder("orders")
                .discovery(() -> List.of(Endpoint.of(a.baseUrl()), Endpoint.of("http://evil.invalid:80")))
                .allowedHosts("127.0.0.1")
                .build();
        assertThat(orders.endpoints()).extracting(e -> e.uri().getHost()).containsOnly("127.0.0.1");
    }

    @Test
    void endpointBasePathIsPrefixed() {
        a.respond("/v2/who", 200, TEXT, "a-v2");
        LoadBalancer orders = LoadBalancer.builder("orders").endpoint(Endpoint.of(a.baseUrl() + "/v2")).build();
        try (ReqHelmeClient client = ReqHelmeClient.builder().requestInterceptor(orders).build()) {
            assertThat(client.get().uri("http://orders/who?x=1").retrieve().body(String.class)).isEqualTo("a-v2");
        }
        assertThat(a.lastRequest().query()).isEqualTo("x=1");
    }

    @Test
    void hedgeWinsOverSlowFirstCopy() {
        AtomicInteger calls = new AtomicInteger();
        a.on("/slow-first", exchange -> {
            if (calls.incrementAndGet() == 1) {
                LoopbackServer.sleep(3_000);
            }
            LoopbackServer.respond(exchange, 200, TEXT, "copy-" + calls.get());
        });
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(a.baseUrl())
                .hedging(HedgePolicy.after(Duration.ofMillis(100))).build()) {
            long start = System.nanoTime();
            String body = client.get().uri("/slow-first").retrieve().body(String.class);
            assertThat(body).isEqualTo("copy-2");
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
        }
        assertThat(calls).hasValue(2);
    }

    @Test
    void hedgingSkipsUnsafeRequestsAndRefusesExplicitOnes() {
        AtomicInteger calls = new AtomicInteger();
        a.on("/pay", exchange -> {
            calls.incrementAndGet();
            LoopbackServer.sleep(300);
            LoopbackServer.respond(exchange, 201, TEXT, "paid");
        });
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(a.baseUrl())
                .hedging(HedgePolicy.after(Duration.ofMillis(50))).build()) {
            assertThat(client.post().uri("/pay").body("x").retrieve().body(String.class)).isEqualTo("paid");
            assertThat(calls).hasValue(1);
            assertThatThrownBy(() -> client.post().uri("/pay").body("x")
                    .hedge(HedgePolicy.after(Duration.ofMillis(50))).retrieve().body(String.class))
                    .isInstanceOf(ReqHelmeConfigurationException.class);
        }
    }

    @Test
    void hedgeBudgetLimitsExtraCopies() {
        AtomicInteger calls = new AtomicInteger();
        a.on("/always-slow", exchange -> {
            calls.incrementAndGet();
            LoopbackServer.sleep(150);
            LoopbackServer.respond(exchange, 200, TEXT, "ok");
        });
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(a.baseUrl())
                .hedging(HedgePolicy.after(Duration.ofMillis(20)).withBudget(0.1, 2.0)).build()) {
            for (int i = 0; i < 10; i++) {
                client.get().uri("/always-slow").retrieve().body(String.class);
            }
        }
        assertThat(calls.get()).isLessThanOrEqualTo(10 + 3);
    }

    @Test
    void shadowMirrorsSafeRequestsWithoutCredentials() throws InterruptedException {
        CountDownLatch mirrored = new CountDownLatch(1);
        List<ShadowTraffic.Result> results = new CopyOnWriteArrayList<>();
        try (ReqHelmeClient shadowClient = ReqHelmeClient.create()) {
            ShadowTraffic shadow = ShadowTraffic.builder(shadowClient, URI.create(b.baseUrl()))
                    .sampleRate(1.0)
                    .onResult(r -> {
                        results.add(r);
                        mirrored.countDown();
                    })
                    .build();
            try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(a.baseUrl()).requestInterceptor(shadow)
                    .build()) {
                assertThat(client.get().uri("/who").header(HttpHeaders.AUTHORIZATION, "Bearer secret").header("X-Trace", "t1")
                        .retrieve().body(String.class)).isEqualTo("a");
                client.post().uri("/who").body("x").retrieve().toBodilessEntity();
                assertThat(mirrored.await(5, TimeUnit.SECONDS)).isTrue();
            }
            assertThat(shadow.mirroredCount()).isEqualTo(1);
        }
        assertThat(results.getFirst().matches()).isTrue();
        assertThat(b.requests()).hasSize(1);
        assertThat(b.lastRequest().header(HttpHeaders.AUTHORIZATION)).isNull();
        assertThat(b.lastRequest().header("X-Trace")).isEqualTo("t1");
    }

    @Test
    void priorityDecidesWhoGetsTheNextPermit() throws Exception {
        ConcurrencyLimiter limiter = new ConcurrencyLimiter("test", 1, 10);
        ConcurrencyLimiter.Permit held = limiter.acquire(context(RequestPriority.NORMAL));
        List<String> order = new CopyOnWriteArrayList<>();
        CountDownLatch queued = new CountDownLatch(2);
        Thread low = Thread.ofVirtual().start(() -> take(limiter, RequestPriority.LOW, "low", order, queued));
        awaitQueued(limiter, 1);
        Thread high = Thread.ofVirtual().start(() -> take(limiter, RequestPriority.HIGH, "high", order, queued));
        awaitQueued(limiter, 2);
        held.close();
        low.join(5_000);
        high.join(5_000);
        assertThat(order).containsExactly("high", "low");
    }

    @Test
    void raisingTheLimitAdmitsWaiters() throws Exception {
        ConcurrencyLimiter limiter = new ConcurrencyLimiter("test", 1, 10);
        limiter.acquire(context(RequestPriority.NORMAL));
        CountDownLatch admitted = new CountDownLatch(1);
        Thread.ofVirtual().start(() -> {
            limiter.acquire(context(RequestPriority.NORMAL));
            admitted.countDown();
        });
        awaitQueued(limiter, 1);
        limiter.setLimit(2);
        assertThat(admitted.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(limiter.inUse()).isEqualTo(2);
    }

    @Test
    void perOriginLimitQueuesSendsToTheSameOrigin() throws Exception {
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger maxInFlight = new AtomicInteger();
        a.on("/busy", exchange -> {
            maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            LoopbackServer.sleep(100);
            inFlight.decrementAndGet();
            LoopbackServer.respond(exchange, 200, TEXT, "ok");
        });
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(a.baseUrl())
                .maxConcurrentRequestsPerOrigin(2).build()) {
            List<Thread> threads = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                threads.add(Thread.ofVirtual().start(() -> client.get().uri("/busy").retrieve().body(String.class)));
            }
            for (Thread thread : threads) {
                thread.join(5_000);
            }
        }
        assertThat(maxInFlight.get()).isLessThanOrEqualTo(2);
    }

    private static ExecutionContext context(RequestPriority priority) {
        ExecutionContext context = ExecutionContext.start(Deadline.after(Duration.ofSeconds(5)), null,
                ExecutionPhase.ADMISSION);
        context.priority(priority);
        return context;
    }

    private static void take(ConcurrencyLimiter limiter, RequestPriority priority, String name, List<String> order,
                             CountDownLatch queued) {
        queued.countDown();
        ConcurrencyLimiter.Permit permit = limiter.acquire(context(priority));
        try {
            order.add(name);
            LoopbackServer.sleep(20);
        } finally {
            permit.close();
        }
    }

    private static void awaitQueued(ConcurrencyLimiter limiter, int expected) {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (limiter.queued() < expected && System.nanoTime() < until) {
            LoopbackServer.sleep(5);
        }
        assertThat(limiter.queued()).isEqualTo(expected);
    }
}

package io.github.reqhelme.client;

import io.github.reqhelme.client.error.HttpClientErrorException;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ThreadSafetyTest {

    private LoopbackServer server;

    @BeforeEach
    void setUp() throws IOException {
        server = new LoopbackServer();
        server.on("/echo-tenant", exchange -> {
            String tenant = exchange.getRequestHeaders().getFirst("X-Tenant");
            LoopbackServer.respond(exchange, 200, "text/plain", tenant == null ? "none" : tenant);
        });
    }

    @AfterEach
    void tearDown() {
        server.close();
    }

    @Test
    void builderMethodsReturnNewInstances() {
        ReqHelmeClient.Builder base = ReqHelmeClient.builder().baseUrl(server.baseUrl());
        ReqHelmeClient.Builder withHeader = base.defaultHeader("X-Tenant", "a");
        assertThat(withHeader).isNotSameAs(base);

        try (ReqHelmeClient plain = base.build(); ReqHelmeClient tenantA = withHeader.build()) {
            assertThat(plain.get().uri("/echo-tenant").retrieve().body(String.class)).isEqualTo("none");
            assertThat(tenantA.get().uri("/echo-tenant").retrieve().body(String.class)).isEqualTo("a");
        }
    }

    @Test
    void sharedBuilderCanBeForkedConcurrently() throws Exception {
        ReqHelmeClient.Builder base = ReqHelmeClient.builder().baseUrl(server.baseUrl());
        List<CompletableFuture<String>> results = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            String tenant = "t" + i;
            results.add(CompletableFuture.supplyAsync(() -> {
                try (ReqHelmeClient client = base.defaultHeader("X-Tenant", tenant).build()) {
                    return client.get().uri("/echo-tenant").retrieve().body(String.class);
                }
            }, r -> Thread.ofVirtual().start(r)));
        }
        for (int i = 0; i < results.size(); i++) {
            assertThat(results.get(i).get(10, TimeUnit.SECONDS)).isEqualTo("t" + i);
        }
    }

    @Test
    void templatesIsolateHeadersUnderConcurrency() throws Exception {
        try (ReqHelmeClient client = ReqHelmeClient.create(server.baseUrl())) {
            RequestTemplate base = client.template().timeout(Duration.ofSeconds(5));
            List<CompletableFuture<String>> results = new ArrayList<>();
            for (int i = 0; i < 200; i++) {
                RequestTemplate tenant = base.header("X-Tenant", "tenant-" + i);
                results.add(tenant.get().uri("/echo-tenant").retrieve().bodyAsync(String.class));
            }
            for (int i = 0; i < results.size(); i++) {
                assertThat(results.get(i).get(10, TimeUnit.SECONDS)).isEqualTo("tenant-" + i);
            }
            assertThat(base.get().uri("/echo-tenant").retrieve().body(String.class)).isEqualTo("none");
        }
    }

    @Test
    void requestTimeoutDoesNotLeakIntoOtherRequests() {
        server.on("/slow", LoopbackServer.delayedHeaders(700, "late"));
        try (ReqHelmeClient client = ReqHelmeClient.create(server.baseUrl())) {
            RequestTemplate base = client.template();
            assertThatThrownBy(() -> base.timeout(Duration.ofMillis(200)).get().uri("/slow")
                    .retrieve().body(String.class)).isInstanceOf(ReqHelmeTimeoutException.class);
            assertThat(base.get().uri("/slow").retrieve().body(String.class)).isEqualTo("late");
        }
    }

    @Test
    void requestExceptionHandlersAreIsolated() {
        server.respond("/missing", 404, "text/plain", "nope");
        try (ReqHelmeClient client = ReqHelmeClient.create(server.baseUrl())) {
            RequestTemplate base = client.template();
            RequestTemplate mapped = base.exceptionHandler(HttpClientErrorException.class,
                    (e, ctx) -> new IllegalStateException("mapped"));
            assertThatThrownBy(() -> mapped.get().uri("/missing").retrieve().body(String.class))
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> base.get().uri("/missing").retrieve().body(String.class))
                    .isInstanceOf(HttpClientErrorException.class);
        }
    }
}

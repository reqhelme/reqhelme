package io.github.reqhelme.client;

import io.github.reqhelme.client.context.ContextPropagator;
import io.github.reqhelme.client.convert.MultipartData;
import io.github.reqhelme.client.error.HttpClientErrorException;
import io.github.reqhelme.client.http.MediaType;
import io.github.reqhelme.client.interceptor.HeaderProvider;
import io.github.reqhelme.core.ConcurrencyLimiter;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.AdmissionRejectedException;
import io.github.reqhelme.core.exception.ReqHelmeConfigurationException;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkloadAndContextTest {

    private static final ThreadLocal<String> TENANT = new ThreadLocal<>();

    private LoopbackServer server;

    @BeforeEach
    void setUp() throws IOException {
        server = new LoopbackServer();
        server.respond("/ok", 200, "text/plain", "ok");
        server.on("/slow", LoopbackServer.delayedHeaders(1_000, "late"));
        server.on("/echo-tenant", exchange -> {
            String tenant = exchange.getRequestHeaders().getFirst("X-Tenant");
            LoopbackServer.respond(exchange, 200, "text/plain", tenant == null ? "none" : tenant);
        });
    }

    @AfterEach
    void tearDown() {
        server.close();
        TENANT.remove();
    }

    @Test
    void groupsIsolateConcurrencyLimits() throws Exception {
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .resourceGroup(ResourceGroup.named("background").maxConcurrentRequests(1).maxQueuedRequests(0))
                .resourceGroup(ResourceGroup.named("premium"))
                .build()) {
            CompletableFuture<String> busy = client.get().uri("/slow").resourceGroup("background")
                    .retrieve().bodyAsync(String.class);
            Thread.sleep(200);
            assertThatThrownBy(() -> client.get().uri("/ok").resourceGroup("background").retrieve().body(String.class))
                    .isInstanceOf(AdmissionRejectedException.class);
            assertThat(client.get().uri("/ok").resourceGroup("premium").retrieve().body(String.class)).isEqualTo("ok");
            assertThat(busy.get(5, TimeUnit.SECONDS)).isEqualTo("late");
        }
    }

    @Test
    void resolverPicksGroupFromAttributes() {
        List<String> chosen = new ArrayList<>();
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .resourceGroup(ResourceGroup.named("premium").sharedConnections())
                .resourceGroupResolver((method, uri, attributes) -> {
                    String group = Boolean.TRUE.equals(attributes.get("premium")) ? "premium" : null;
                    chosen.add(String.valueOf(group));
                    return group;
                })
                .build()) {
            client.get().uri("/ok").attribute("premium", true).retrieve().body(String.class);
            client.get().uri("/ok").retrieve().body(String.class);
            assertThat(chosen).containsExactly("premium", "null");
        }
    }

    @Test
    void unknownGroupFailsClearly() {
        try (ReqHelmeClient client = ReqHelmeClient.create(server.baseUrl())) {
            assertThatThrownBy(() -> client.get().uri("/ok").resourceGroup("missing").retrieve().body(String.class))
                    .isInstanceOf(ReqHelmeConfigurationException.class).hasMessageContaining("missing");
        }
    }

    @Test
    void globalLimiterIsSharedAcrossClients() throws Exception {
        ConcurrencyLimiter global = new ConcurrencyLimiter("test-global", 1, 0);
        try (ReqHelmeClient a = ReqHelmeClient.builder().baseUrl(server.baseUrl()).globalLimiter(global).build();
             ReqHelmeClient b = ReqHelmeClient.builder().baseUrl(server.baseUrl()).globalLimiter(global).build()) {
            CompletableFuture<String> busy = a.get().uri("/slow").retrieve().bodyAsync(String.class);
            Thread.sleep(200);
            assertThatThrownBy(() -> b.get().uri("/ok").retrieve().body(String.class))
                    .isInstanceOf(AdmissionRejectedException.class);
            busy.get(5, TimeUnit.SECONDS);
            assertThat(b.get().uri("/ok").retrieve().body(String.class)).isEqualTo("ok");
        }
    }

    @Test
    void contextIsPropagatedToAsyncWorkersAndRestored() throws Exception {
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .contextPropagator(ContextPropagator.threadLocal(TENANT))
                .requestInitializer(request -> {
                    String tenant = TENANT.get();
                    if (tenant != null) {
                        request.headers().set("X-Tenant", tenant);
                    }
                })
                .build()) {
            List<CompletableFuture<String>> results = new ArrayList<>();
            for (int i = 0; i < 50; i++) {
                TENANT.set("tenant-" + i);
                results.add(client.get().uri("/echo-tenant").retrieve().bodyAsync(String.class));
            }
            TENANT.remove();
            for (int i = 0; i < results.size(); i++) {
                assertThat(results.get(i).get(5, TimeUnit.SECONDS)).isEqualTo("tenant-" + i);
            }
        }
    }

    @Test
    void requestResultCarriesFailuresInsteadOfThrowing() {
        server.respond("/missing", 404, "text/plain", "nope");
        try (ReqHelmeClient client = ReqHelmeClient.create(server.baseUrl())) {
            RequestResult<String> ok = client.get().uri("/ok").retrieve().toResult(String.class);
            assertThat(ok.isSuccess()).isTrue();
            assertThat(ok.body()).isEqualTo("ok");
            assertThat(ok.remoteOutcome()).isEqualTo(RemoteOutcome.SUCCESS);
            assertThat(ok.phases()).isNotEmpty();

            RequestResult<String> missing = client.get().uri("/missing").retrieve().toResult(String.class);
            assertThat(missing.isSuccess()).isFalse();
            assertThat(missing.status().value()).isEqualTo(404);
            assertThat(missing.failure()).isInstanceOf(HttpClientErrorException.class);
            assertThatThrownBy(missing::orElseThrow).isInstanceOf(HttpClientErrorException.class);

            RequestResult<String> late = client.get().uri("/slow").timeout(Duration.ofMillis(200))
                    .retrieve().toResult(String.class);
            assertThat(late.failure()).isInstanceOf(ReqHelmeTimeoutException.class);
            assertThat(late.remoteOutcome()).isEqualTo(RemoteOutcome.UNKNOWN);
        }
    }

    @Test
    void asyncResultAtDeadline() throws Exception {
        try (ReqHelmeClient client = ReqHelmeClient.create(server.baseUrl())) {
            RequestResult<String> late = client.get().uri("/slow").timeout(Duration.ofMillis(200))
                    .retrieve().toResultAsync(String.class).get(5, TimeUnit.SECONDS);
            assertThat(late.failure()).isInstanceOf(ReqHelmeTimeoutException.class);
        }
    }

    @Test
    void multipartWithFileAndTextParts(@TempDir Path dir) throws IOException {
        Path file = Files.writeString(dir.resolve("invoice.txt"), "file-content");
        server.respond("/upload", 200, "text/plain", "ok");
        try (ReqHelmeClient client = ReqHelmeClient.create(server.baseUrl())) {
            client.post().uri("/upload")
                    .body(MultipartData.create()
                            .part("description", "Invoice \"Q4\"")
                            .file("file", file, MediaType.TEXT_PLAIN))
                    .retrieve().toBodilessEntity();
        }
        LoopbackServer.Recorded request = server.lastRequest();
        assertThat(request.header("Content-Type")).startsWith("multipart/form-data;boundary=");
        String body = new String(request.body(), StandardCharsets.UTF_8);
        assertThat(body).contains("name=\"description\"").contains("Invoice \"Q4\"")
                .contains("name=\"file\"; filename=\"invoice.txt\"").contains("file-content");
    }

    @Test
    void apiVersionInPathSegment() {
        server.respond("/v2/customers", 200, "text/plain", "v2");
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .apiVersionInserter(ApiVersionInserter.pathSegment(0)).defaultApiVersion("v2").build()) {
            assertThat(client.get().uri("/customers").retrieve().body(String.class)).isEqualTo("v2");
        }
    }

    @Test
    void headerProvidersReadContextOnlyForMatchingHosts() throws Exception {
        HeaderProvider tenant = (destination, headers) -> headers.accept("X-Tenant", TENANT.get());
        try (ReqHelmeClient matching = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .contextPropagator(ContextPropagator.threadLocal(TENANT))
                .headerProvider(tenant, "127.0.0.1")
                .build();
             ReqHelmeClient elsewhere = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                     .headerProvider(tenant, "*.example.com")
                     .build()) {
            TENANT.set("acme");
            assertThat(matching.get().uri("/echo-tenant").retrieve().body(String.class)).isEqualTo("acme");
            assertThat(matching.get().uri("/echo-tenant").retrieve().bodyAsync(String.class).get(5, TimeUnit.SECONDS))
                    .isEqualTo("acme");
            assertThat(elsewhere.get().uri("/echo-tenant").retrieve().body(String.class)).isEqualTo("none");
        }
    }

    @Test
    void headerProvidersCannotSetCredentials() {
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .headerProvider((destination, headers) -> headers.accept("Authorization", "Bearer leaked"))
                .build()) {
            assertThatThrownBy(() -> client.get().uri("/ok").retrieve().body(String.class))
                    .hasStackTraceContaining("credential header");
        }
    }
}

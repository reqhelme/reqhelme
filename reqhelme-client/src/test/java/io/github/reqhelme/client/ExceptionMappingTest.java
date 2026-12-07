package io.github.reqhelme.client;

import io.github.reqhelme.client.error.ExceptionHandlers;
import io.github.reqhelme.client.error.HttpClientErrorException;
import io.github.reqhelme.client.error.HttpStatusException;
import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.core.exception.ReqHelmeConfigurationException;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExceptionMappingTest {

    static final class DownstreamUnavailable extends RuntimeException {
        DownstreamUnavailable(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private LoopbackServer server;

    @BeforeEach
    void setUp() throws IOException {
        server = new LoopbackServer();
        server.respond("/missing", 404, "text/plain", "nope");
        server.on("/slow", LoopbackServer.delayedHeaders(3_000, "late"));
    }

    @AfterEach
    void tearDown() {
        server.close();
    }

    @Test
    void noHandlersMeansStandardExceptions() {
        try (ReqHelmeClient client = ReqHelmeClient.create(server.baseUrl())) {
            assertThatThrownBy(() -> client.get().uri("/missing").retrieve().body(String.class))
                    .isInstanceOf(HttpClientErrorException.class);
        }
    }

    @Test
    void precedenceRequestEndpointClientHostGlobal() {
        ExceptionHandlers shared = ExceptionHandlers.builder()
                .global(HttpStatusException.class, e -> new DownstreamUnavailable("global", e))
                .host("127.0.0.1", HttpStatusException.class, e -> new DownstreamUnavailable("host", e))
                .build();
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .exceptionHandlers(shared)
                .exceptionHandler(HttpStatusException.class, e -> new DownstreamUnavailable("client", e))
                .endpointExceptionHandler(HttpMethod.GET, "/missing", HttpStatusException.class,
                        (e, ctx) -> new DownstreamUnavailable("endpoint " + ctx.uriTemplate(), e))
                .build()) {

            assertThatThrownBy(() -> client.get().uri("/missing")
                    .exceptionHandler(HttpStatusException.class, e -> new DownstreamUnavailable("request", e))
                    .retrieve().body(String.class))
                    .hasMessage("request");
            assertThatThrownBy(() -> client.get().uri("/missing").retrieve().body(String.class))
                    .hasMessage("endpoint /missing");
            assertThatThrownBy(() -> client.get().uri("/{path}", "missing").retrieve().body(String.class))
                    .hasMessage("client")
                    .hasCauseInstanceOf(HttpClientErrorException.class);
        }
    }

    @Test
    void syncAndAsyncMapTimeoutsTheSameWay() {
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .timeout(Duration.ofMillis(200))
                .exceptionHandler(ReqHelmeTimeoutException.class, e -> new DownstreamUnavailable("timeout", e))
                .build()) {
            assertThatThrownBy(() -> client.get().uri("/slow").retrieve().body(String.class))
                    .isInstanceOf(DownstreamUnavailable.class);
            assertThatThrownBy(() -> client.get().uri("/slow").retrieve().bodyAsync(String.class)
                    .get(5, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(DownstreamUnavailable.class);
        }
    }

    @Test
    void failingHandlerKeepsTheOriginalFailure() {
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .exceptionHandler(HttpStatusException.class, e -> {
                    throw new IllegalArgumentException("handler bug");
                })
                .build()) {
            assertThatThrownBy(() -> client.get().uri("/missing").retrieve().body(String.class))
                    .isInstanceOf(IllegalArgumentException.class)
                    .satisfies(e -> assertThat(e.getSuppressed()).hasAtLeastOneElementOfType(HttpClientErrorException.class));
        }
    }

    @Test
    void duplicateRequestHandlersFailWhenRegistered() {
        try (ReqHelmeClient client = ReqHelmeClient.create(server.baseUrl())) {
            ReqHelmeClient.RequestHeadersSpec<?> spec = client.get().uri("/missing")
                    .exceptionHandler(HttpStatusException.class, (e, ctx) -> new DownstreamUnavailable("a", e));
            assertThatThrownBy(() -> spec.exceptionHandler(HttpStatusException.class,
                    (e, ctx) -> new DownstreamUnavailable("b", e)))
                    .isInstanceOf(ReqHelmeConfigurationException.class);
        }
    }
}

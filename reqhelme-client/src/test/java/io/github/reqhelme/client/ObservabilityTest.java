package io.github.reqhelme.client;

import io.github.reqhelme.client.observe.LogFormat;
import io.github.reqhelme.client.observe.LoggingOptions;
import io.github.reqhelme.client.observe.Redactor;
import io.github.reqhelme.client.observe.RequestSummary;
import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ObservabilityTest {

    private LoopbackServer server;
    private final List<String> lines = new CopyOnWriteArrayList<>();
    private final List<RequestSummary> summaries = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        server = new LoopbackServer();
        server.respond("/ok", 200, "text/plain", "ok");
        server.on("/slow", LoopbackServer.delayedHeaders(1_000, "late"));
        server.on("/with-cookie", exchange -> {
            exchange.getResponseHeaders().add("Set-Cookie", "session=abc");
            LoopbackServer.respond(exchange, 200, "text/plain", "ok");
        });
    }

    @AfterEach
    void tearDown() {
        server.close();
    }

    private LoggingOptions captured(LogFormat format) {
        return LoggingOptions.defaults().format(format).sink(lines::add);
    }

    @Test
    void tableShowsMeasuredPhasesOnly() {
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .logging(captured(LogFormat.TABLE)).build()) {
            client.get().uri("/ok?secret=1").retrieve().body(String.class);
        }
        assertThat(lines).hasSize(1);
        String table = lines.getFirst();
        assertThat(table).contains("GET http://127.0.0.1:").contains("/ok").contains("200").contains("SUCCESS")
                .contains("AWAIT_RESPONSE").doesNotContain("secret=1").doesNotContain("QUEUED");
    }

    @Test
    void jsonIsSingleLineAndEscaped() {
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .logging(captured(LogFormat.JSON)).build()) {
            client.get().uri("/ok").retrieve().body(String.class);
        }
        String json = lines.getFirst();
        assertThat(json).startsWith("{\"requestId\":").endsWith("}").doesNotContain("\n")
                .contains("\"status\":200").contains("\"outcome\":\"SUCCESS\"").contains("\"phasesMs\":{");
    }

    @Test
    void headersAreRedacted() {
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .logging(captured(LogFormat.COMPACT).detail(LoggingOptions.Detail.HEADERS)
                        .format(LogFormat.TABLE)
                        .redactor(Redactor.defaults().withSensitiveHeaders("X-Internal")))
                .build()) {
            client.get().uri("/with-cookie")
                    .header("Authorization", "Bearer super-secret")
                    .header("X-Session-Token", "t0k3n")
                    .header("X-Internal", "hidden")
                    .header("X-Trace", "visible")
                    .retrieve().body(String.class);
        }
        String table = lines.getFirst();
        assertThat(table).doesNotContain("super-secret").doesNotContain("t0k3n").doesNotContain("hidden")
                .doesNotContain("session=abc").contains("X-Trace: visible").contains("***");
    }

    @Test
    void failuresAreLoggedAndSlowThresholdSkipsFastSuccesses() {
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .logging(captured(LogFormat.COMPACT).slowThreshold(Duration.ofSeconds(10))).build()) {
            client.get().uri("/ok").retrieve().body(String.class);
            assertThatThrownBy(() -> client.get().uri("/slow").timeout(Duration.ofMillis(200))
                    .retrieve().body(String.class)).isInstanceOf(ReqHelmeTimeoutException.class);
        }
        assertThat(lines).hasSize(1);
        assertThat(lines.getFirst()).contains("TIMEOUT").contains("ReqHelmeTimeoutException");
    }

    @Test
    void requestLoggingWorksWhenClientLoggingIsOff() {
        try (ReqHelmeClient client = ReqHelmeClient.create(server.baseUrl())) {
            client.get().uri("/ok").retrieve().body(String.class);
            client.get().uri("/ok").logging(captured(LogFormat.COMPACT)).retrieve().body(String.class);
        }
        assertThat(lines).hasSize(1);
        assertThat(lines.getFirst()).startsWith("reqhelme ");
    }

    @Test
    void observersReceiveSummariesAndCannotBreakRequests() {
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .name("orders")
                .observer(summaries::add)
                .observer(summary -> {
                    throw new IllegalStateException("broken observer");
                })
                .build()) {
            assertThat(client.get().uri("/{path}", "ok").retrieve().body(String.class)).isEqualTo("ok");
        }
        RequestSummary summary = summaries.getFirst();
        assertThat(summary.clientName()).isEqualTo("orders");
        assertThat(summary.uriTemplate()).isEqualTo("/{path}");
        assertThat(summary.outcome()).isEqualTo(RequestSummary.Outcome.SUCCESS);
        assertThat(summary.phases()).containsKey(ExecutionPhase.AWAIT_RESPONSE);
        assertThat(summary.requestHeaders()).isNull();
    }

    @Test
    void sanitizeRemovesControlCharacters() {
        assertThat(Redactor.sanitize("a\r\nInjected: yes\u0000")).doesNotContain("\r").doesNotContain("\n")
                .doesNotContain("\u0000");
    }

    @Test
    void sampledLoggingAlwaysKeepsFailures() {
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .logging(captured(LogFormat.COMPACT).sampleSuccesses(0.0)).build()) {
            for (int i = 0; i < 5; i++) {
                client.get().uri("/ok").retrieve().body(String.class);
            }
            assertThatThrownBy(() -> client.get().uri("/missing").retrieve().body(String.class))
                    .isInstanceOf(RuntimeException.class);
        }
        assertThat(lines).hasSize(1);
        assertThat(lines.getFirst()).contains("/missing");
    }
}

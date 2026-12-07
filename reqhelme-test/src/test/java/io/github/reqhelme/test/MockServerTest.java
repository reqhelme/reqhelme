package io.github.reqhelme.test;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.error.HttpServerErrorException;
import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import io.github.reqhelme.core.exception.TransportException;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ReqHelmeMockTest
class MockServerTest {

    private static final String TENANT = "X-Tenant";

    @Test
    void servesStubsOverRealSockets(MockServer server) {
        server.mock().on(HttpMethod.GET, "/orders/{id}").header(TENANT, "acme")
                .respond(MockResponse.json(200, "{\"id\":7}").header(TENANT, "acme"));
        try (ReqHelmeClient client = ReqHelmeClient.create(server.baseUrl())) {
            assertThat(client.get().uri("/orders/7").header(TENANT, "acme").retrieve().body(String.class))
                    .isEqualTo("{\"id\":7}");
        }
        server.mock().verify(HttpMethod.GET, "/orders/{id}").times(1);
        assertThat(server.mock().requests().getFirst().uri().getPort()).isEqualTo(server.port());
    }

    @Test
    void sequencesAndPostBodies(MockServer server) {
        server.mock().on(HttpMethod.POST, "/jobs").body(b -> b.contains("report"))
                .respond(MockResponse.status(503), MockResponse.text(201, "created"));
        try (ReqHelmeClient client = ReqHelmeClient.create(server.baseUrl())) {
            assertThatThrownBy(() -> client.post().uri("/jobs").body("report").retrieve().body(String.class))
                    .isInstanceOf(HttpServerErrorException.class);
            assertThat(client.post().uri("/jobs").body("report").retrieve().body(String.class)).isEqualTo("created");
        }
        assertThat(server.mock().requests().getLast().bodyAsString()).isEqualTo("report");
    }

    @Test
    void wireDelayHitsTheClientDeadline(MockServer server) {
        server.mock().on(HttpMethod.GET, "/slow").respond(MockResponse.text(200, "late").delay(Duration.ofSeconds(2)));
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .timeout(Duration.ofMillis(300)).build()) {
            assertThatThrownBy(() -> client.get().uri("/slow").retrieve().body(String.class))
                    .isInstanceOf(ReqHelmeTimeoutException.class);
        }
    }

    @Test
    void resetFaultDropsTheConnection(MockServer server) {
        server.mock().on(HttpMethod.GET, "/reset").respond(MockResponse.fault(MockFault.CONNECTION_RESET));
        try (ReqHelmeClient client = ReqHelmeClient.create(server.baseUrl())) {
            assertThatThrownBy(() -> client.get().uri("/reset").retrieve().body(String.class))
                    .isInstanceOf(TransportException.class);
        }
    }

    @Test
    void trickleArrivesSlowly(MockServer server) {
        server.mock().on(HttpMethod.GET, "/trickle")
                .respond(MockResponse.text(200, "abcdef").trickle(Duration.ofMillis(100)));
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .timeout(Duration.ofMillis(300)).build()) {
            assertThatThrownBy(() -> client.get().uri("/trickle").retrieve().body(String.class))
                    .isInstanceOf(ReqHelmeTimeoutException.class);
        }
    }

    @Test
    void inMemoryMockIsIsolatedPerTest(MockHttp mock) {
        assertThat(mock.requests()).isEmpty();
        mock.on(HttpMethod.GET, "/ping").respond(MockResponse.text(200, "pong"));
        try (ReqHelmeClient client = ReqHelmeClient.builder().transport(mock).baseUrl("http://service").build()) {
            assertThat(client.get().uri("/ping").retrieve().body(String.class)).isEqualTo("pong");
        }
    }

    @Test
    void unmatchedRequestsGet501AndAreRecorded() {
        MockHttp mock = MockHttp.create();
        try (MockServer server = mock.startServer();
             ReqHelmeClient client = ReqHelmeClient.create(server.baseUrl())) {
            assertThatThrownBy(() -> client.get().uri("/nothing").retrieve().body(String.class))
                    .isInstanceOf(HttpServerErrorException.class)
                    .hasMessageContaining("501");
        }
        assertThat(mock.unmatchedRequests()).hasSize(1);
    }
}

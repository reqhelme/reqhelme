package io.github.reqhelme.openapi;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.error.HttpClientErrorException;
import io.github.reqhelme.client.http.ResponseEntity;
import io.github.reqhelme.test.MockHttp;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OpenApiMockTest {

    private OpenApiMock load(MockHttp mock) throws IOException {
        try (InputStream spec = getClass().getResourceAsStream("/payments-api.yaml")) {
            return OpenApiMock.register(mock, spec);
        }
    }

    @Test
    void servesExamplesAndGeneratedResponses() throws IOException {
        MockHttp mock = MockHttp.create();
        OpenApiMock contract = load(mock);
        assertThat(contract.operations()).containsExactlyInAnyOrder("GET /api/payments/{id}", "POST /api/payments");

        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl("http://payments.test/api").transport(mock).build()) {
            assertThat(client.get().uri("/payments/{id}", "p-1").retrieve().body(String.class))
                    .contains("\"status\":\"SETTLED\"");

            String created = client.post().uri("/payments").header("Idempotency-Key", "k1")
                    .body("{\"amount\":5}").retrieve().body(String.class);
            assertThat(created).contains("\"id\":\"00000000-0000-0000-0000-000000000000\"")
                    .contains("\"status\":\"PENDING\"");
        }
        assertThat(contract.violations()).isEmpty();
    }

    @Test
    void violationsAreAnsweredWith400AndRecorded() throws IOException {
        MockHttp mock = MockHttp.create();
        OpenApiMock contract = load(mock);
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl("http://payments.test/api").transport(mock).build()) {
            assertThatThrownBy(() -> client.post().uri("/payments").body("{}").retrieve().body(String.class))
                    .isInstanceOf(HttpClientErrorException.class);
        }
        assertThat(contract.violations()).containsExactly(
                "POST /api/payments: missing required header Idempotency-Key");
    }

    @Test
    void remoteReferencesAreRejected() {
        String spec = """
                openapi: 3.0.3
                paths:
                  /x:
                    get:
                      responses:
                        '200':
                          $ref: 'https://attacker.example/evil.yaml#/responses/x'
                """;
        assertThatThrownBy(() -> OpenApiMock.register(MockHttp.create(),
                new ByteArrayInputStream(spec.getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Only local $refs");
    }

    @Test
    void responseRangesLikeTwoXxAreAnsweredWith200() throws IOException {
        String spec = """
                openapi: 3.0.3
                info:
                  title: ranges
                  version: "1"
                paths:
                  /health:
                    get:
                      responses:
                        "2XX":
                          description: up
                          content:
                            application/json:
                              example:
                                status: UP
                """;
        MockHttp mock = MockHttp.create();
        OpenApiMock.register(mock, new ByteArrayInputStream(spec.getBytes(StandardCharsets.UTF_8)));
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl("http://health.test").transport(mock).build()) {
            ResponseEntity<String> response = client.get().uri("/health").retrieve().toEntity(String.class);
            assertThat(response.status().value()).isEqualTo(200);
            assertThat(response.body()).contains("\"status\":\"UP\"");
        }
    }
}

package io.github.reqhelme.test;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.auth.Auth;
import io.github.reqhelme.client.auth.OAuth2ClientCredentials;
import io.github.reqhelme.client.error.HttpServerErrorException;
import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.client.resilience.RetryPolicy;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import io.github.reqhelme.core.exception.TransportException;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MockHttpTest {

    private static final RetryPolicy FAST_RETRY = RetryPolicy.defaults()
            .backoff(Duration.ofMillis(5), 1.0, Duration.ofMillis(5)).jitter(0);

    private final MockHttp mock = MockHttp.create();

    private ReqHelmeClient client(ReqHelmeClient.Builder builder) {
        return builder.baseUrl("http://payments.test").transport(mock).build();
    }

    @Test
    void stubsMatchTemplatesQueryAndHeaders() {
        mock.on(HttpMethod.GET, "/customers/{id}").query("expand", "orders").header("X-Tenant", "t1")
                .respond(MockResponse.json(200, "\"with orders\""));
        mock.on(HttpMethod.GET, "/customers/{id}").respond(MockResponse.text(200, "plain"));
        try (ReqHelmeClient client = client(ReqHelmeClient.builder())) {
            assertThat(client.get().uri("/customers/7").retrieve().body(String.class)).isEqualTo("plain");
        }
        mock.verify(HttpMethod.GET, "/customers/{id}").times(1);
    }

    @Test
    void unmatchedRequestsFailClosed() {
        try (ReqHelmeClient client = client(ReqHelmeClient.builder())) {
            assertThatThrownBy(() -> client.get().uri("/unknown").retrieve().body(String.class))
                    .isInstanceOf(MockMismatchException.class)
                    .hasMessageContaining("/unknown");
        }
    }

    @Test
    void sequencesDriveRetries() {
        mock.on(HttpMethod.GET, "/rates").respond(MockResponse.status(503), MockResponse.text(200, "ok"));
        try (ReqHelmeClient client = client(ReqHelmeClient.builder().retry(FAST_RETRY))) {
            assertThat(client.get().uri("/rates").retrieve().body(String.class)).isEqualTo("ok");
        }
        mock.verify(HttpMethod.GET, "/rates").times(2);
    }

    @Test
    void faultsBehaveLikeRealTransportFailures() {
        mock.on(HttpMethod.GET, "/refused").respond(MockResponse.fault(MockFault.CONNECTION_REFUSED));
        mock.on(HttpMethod.GET, "/hang").respond(MockResponse.fault(MockFault.NO_RESPONSE));
        mock.on(HttpMethod.GET, "/down").respond(MockResponse.status(503));
        try (ReqHelmeClient client = client(ReqHelmeClient.builder())) {
            assertThatThrownBy(() -> client.get().uri("/refused").retrieve().body(String.class))
                    .isInstanceOf(TransportException.class);
            assertThatThrownBy(() -> client.get().uri("/hang").timeout(Duration.ofMillis(200))
                    .retrieve().body(String.class))
                    .isInstanceOf(ReqHelmeTimeoutException.class);
            assertThatThrownBy(() -> client.get().uri("/down").retrieve().body(String.class))
                    .isInstanceOf(HttpServerErrorException.class);
        }
    }

    @Test
    void delaysAndTrickleRespectTheDeadline() {
        mock.on(HttpMethod.GET, "/slow").respond(MockResponse.text(200, "late").delay(Duration.ofSeconds(5)));
        mock.on(HttpMethod.GET, "/trickle").respond(MockResponse.text(200, "x".repeat(50))
                .trickle(Duration.ofMillis(50)));
        try (ReqHelmeClient client = client(ReqHelmeClient.builder())) {
            long start = System.nanoTime();
            assertThatThrownBy(() -> client.get().uri("/slow").timeout(Duration.ofMillis(200))
                    .retrieve().body(String.class)).isInstanceOf(ReqHelmeTimeoutException.class);
            assertThatThrownBy(() -> client.get().uri("/trickle").timeout(Duration.ofMillis(300))
                    .retrieve().body(String.class)).isInstanceOf(ReqHelmeTimeoutException.class);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
        }
    }

    @Test
    void requestsAreRecordedAfterAuthAndInterceptors() {
        mock.on(HttpMethod.POST, "/payments").respond(MockResponse.status(201));
        try (ReqHelmeClient client = client(ReqHelmeClient.builder().defaultHeader("X-Client", "demo"))) {
            client.post().uri("/payments").body("{\"amount\":5}").retrieve().toBodilessEntity();
        }
        RecordedRequest request = mock.verify(HttpMethod.POST, "/payments").times(1).requests().getFirst();
        assertThat(request.header("X-Client")).isEqualTo("demo");
        assertThat(request.bodyAsString()).isEqualTo("{\"amount\":5}");
    }

    @Test
    void tokenStubsVerificationFiltersAndRecordedSummaries() {
        mock.on(HttpMethod.POST, "/oauth/token").respond(MockResponse.oauth2Token("token-1", Duration.ofMinutes(5)));
        mock.on(HttpMethod.GET, "/orders").respond(MockResponse.status(503), MockResponse.json(200, "[]"));
        RecordingObserver recorder = new RecordingObserver();
        try (ReqHelmeClient tokenClient = ReqHelmeClient.builder().transport(mock).build();
             ReqHelmeClient client = client(ReqHelmeClient.builder().retry(FAST_RETRY).observer(recorder)
                     .auth(Auth.tokens(OAuth2ClientCredentials.builder(URI.create("http://idp.test/oauth/token"))
                             .clientId("app").clientSecret("secret").client(tokenClient).build())))) {
            assertThat(client.get().uri("/orders?status={status}", "open").retrieve().body(String.class))
                    .isEqualTo("[]");
        }
        mock.verify(HttpMethod.POST, "/oauth/token").withBodyContaining("grant_type=client_credentials").times(1);
        mock.verify(HttpMethod.GET, "/orders")
                .withHeader("Authorization", "Bearer token-1")
                .withQueryParam("status", "open")
                .times(2);
        mock.verify(HttpMethod.GET, "/orders").withoutHeader("Authorization").never();
        assertThat(recorder.forUriTemplate("/orders?status={status}"))
                .singleElement()
                .satisfies(summary -> assertThat(summary.attempts()).isEqualTo(2));
    }

    @Test
    void recordedRequestsCarryAttemptsSequenceAndOrder() {
        mock.on(HttpMethod.POST, "/orders").respond(MockResponse.status(201));
        mock.on(HttpMethod.GET, "/rates").respond(MockResponse.status(503), MockResponse.text(200, "ok"));
        try (ReqHelmeClient client = client(ReqHelmeClient.builder().retry(FAST_RETRY))) {
            client.post().uri("/orders").body("{}").retrieve().toBodilessEntity();
            client.get().uri("/rates").retrieve().body(String.class);
        }
        assertThat(mock.verify(HttpMethod.GET, "/rates").requests())
                .extracting(RecordedRequest::attempt).containsExactly(1, 2);
        assertThat(mock.requests()).extracting(RecordedRequest::sequence).containsExactly(1L, 2L, 3L);
        assertThat(mock.requests().getFirst().receivedAt()).isNotNull();
        mock.inOrder().verify(HttpMethod.POST, "/orders").verify(HttpMethod.GET, "/rates");
        assertThatThrownBy(() -> mock.inOrder().verify(HttpMethod.GET, "/rates").verify(HttpMethod.POST, "/orders"))
                .isInstanceOf(AssertionError.class);
    }
}

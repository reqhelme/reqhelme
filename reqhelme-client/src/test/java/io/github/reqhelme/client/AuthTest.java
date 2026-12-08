package io.github.reqhelme.client;

import io.github.reqhelme.client.auth.AccessToken;
import io.github.reqhelme.client.auth.Auth;
import io.github.reqhelme.client.auth.AuthenticationException;
import io.github.reqhelme.client.auth.JsonTokenEndpoint;
import io.github.reqhelme.client.auth.OAuth2ClientCredentials;
import io.github.reqhelme.client.auth.RejectedTokenPolicy;
import io.github.reqhelme.client.auth.TokenCacheOptions;
import io.github.reqhelme.client.auth.TokenSource;
import io.github.reqhelme.client.error.HttpClientErrorException;
import io.github.reqhelme.core.exception.ReqHelmeConfigurationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthTest {

    private LoopbackServer api;
    private LoopbackServer other;
    private LoopbackServer idp;
    private final AtomicInteger tokenCalls = new AtomicInteger();

    @BeforeEach
    void setUp() throws IOException {
        api = new LoopbackServer();
        other = new LoopbackServer();
        idp = new LoopbackServer();
        api.on("/me", exchange -> {
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            if ("Bearer stale".equals(auth)) {
                LoopbackServer.respond(exchange, 401, "text/plain", "expired");
            } else {
                LoopbackServer.respond(exchange, 200, "text/plain", auth == null ? "anonymous" : auth);
            }
        });
        api.on("/me-403", exchange -> {
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            LoopbackServer.respond(exchange, "Bearer stale".equals(auth) ? 403 : 200, "text/plain", String.valueOf(auth));
        });
        other.on("/me", exchange -> LoopbackServer.respond(exchange, 200, "text/plain",
                String.valueOf(exchange.getRequestHeaders().getFirst("Authorization"))));
    }

    @AfterEach
    void tearDown() {
        api.close();
        other.close();
        idp.close();
    }

    @Test
    void credentialsGoOnlyToTheBaseUrlOrigin() {
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(api.baseUrl())
                .auth(Auth.bearer("secret")).build()) {
            assertThat(client.get().uri("/me").retrieve().body(String.class)).isEqualTo("Bearer secret");
            assertThat(client.get().uri(other.url("/me")).retrieve().body(String.class)).isEqualTo("null");
            assertThat(client.get().uri("/me").noAuth().retrieve().body(String.class)).isEqualTo("anonymous");
        }
    }

    @Test
    void authWithoutBaseUrlOrHostsIsRejected() {
        assertThatThrownBy(() -> ReqHelmeClient.builder().auth(Auth.bearer("x")).build())
                .isInstanceOf(ReqHelmeConfigurationException.class);
        try (ReqHelmeClient client = ReqHelmeClient.builder().auth(Auth.bearer("x"), "127.0.0.1").build()) {
            assertThat(client.get().uri(api.url("/me")).retrieve().body(String.class)).isEqualTo("Bearer x");
        }
    }

    @Test
    void basicAndApiKeyProvidersNeverPrintSecrets() {
        assertThat(Auth.basic("user", "p4ss".toCharArray()).toString()).doesNotContain("p4ss");
        assertThat(Auth.apiKey("X-Api-Key", "k3y").toString()).doesNotContain("k3y");
        assertThat(AccessToken.of("t0k3n", Duration.ofMinutes(5)).toString()).doesNotContain("t0k3n");
    }

    @Test
    void concurrentRequestsShareOneTokenAcquisition() throws Exception {
        TokenSource slowSource = deadline -> {
            tokenCalls.incrementAndGet();
            LoopbackServer.sleep(300);
            return AccessToken.of("fresh", Duration.ofMinutes(10));
        };
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(api.baseUrl())
                .auth(Auth.tokens(slowSource)).build()) {
            List<CompletableFuture<String>> results = new ArrayList<>();
            for (int i = 0; i < 200; i++) {
                results.add(client.get().uri("/me").retrieve().bodyAsync(String.class));
            }
            for (CompletableFuture<String> result : results) {
                assertThat(result.get(10, TimeUnit.SECONDS)).isEqualTo("Bearer fresh");
            }
        }
        assertThat(tokenCalls).hasValue(1);
    }

    @Test
    void rejectedTokenIsInvalidatedAndTheRequestReplayedOnce() {
        List<String> issued = List.of("stale", "fresh");
        TokenSource source = deadline -> AccessToken.of(issued.get(Math.min(tokenCalls.getAndIncrement(), 1)),
                Duration.ofMinutes(10));
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(api.baseUrl())
                .auth(Auth.tokens(source)).build()) {
            assertThat(client.get().uri("/me").retrieve().body(String.class)).isEqualTo("Bearer fresh");
        }
        assertThat(tokenCalls).hasValue(2);
    }

    @Test
    void persistent401IsReplayedOnlyOnce() {
        TokenSource source = deadline -> {
            tokenCalls.incrementAndGet();
            return AccessToken.of("stale", Duration.ofMinutes(10));
        };
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(api.baseUrl())
                .auth(Auth.tokens(source)).build()) {
            assertThat(client.get().uri("/me").retrieve().acceptStatus(401).toBodilessEntity().status().value())
                    .isEqualTo(401);
        }
        assertThat(tokenCalls).hasValue(2);
    }

    @Test
    void failedAcquisitionFailsFastInsteadOfStampeding() {
        TokenSource failing = deadline -> {
            tokenCalls.incrementAndGet();
            throw new IOException("idp down");
        };
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(api.baseUrl())
                .auth(Auth.tokens(failing, TokenCacheOptions.defaults().failureBackoff(Duration.ofSeconds(5))))
                .build()) {
            for (int i = 0; i < 5; i++) {
                assertThatThrownBy(() -> client.get().uri("/me").retrieve().body(String.class))
                        .isInstanceOf(AuthenticationException.class)
                        .satisfies(e -> assertThat(e.getMessage()).doesNotContain("idp down"));
            }
        }
        assertThat(tokenCalls).hasValue(1);
    }

    @Test
    void tokenRefreshesBeforeExpiry() throws Exception {
        TokenSource source = deadline -> AccessToken.of("t" + tokenCalls.incrementAndGet(), Duration.ofSeconds(2));
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(api.baseUrl())
                .auth(Auth.tokens(source, TokenCacheOptions.defaults().refreshBefore(Duration.ofMillis(800))
                        .clockSkew(Duration.ZERO)))
                .build()) {
            assertThat(client.get().uri("/me").retrieve().body(String.class)).isEqualTo("Bearer t1");
            Thread.sleep(1_400);
            client.get().uri("/me").retrieve().body(String.class);
            Thread.sleep(200);
            assertThat(client.get().uri("/me").retrieve().body(String.class)).isEqualTo("Bearer t2");
        }
    }

    @Test
    void oauth2ClientCredentialsGrant() {
        idp.on("/token", exchange -> {
            tokenCalls.incrementAndGet();
            String authorization = exchange.getRequestHeaders().getFirst("Authorization");
            String body = idp.lastRequest().bodyAsString();
            boolean ok = ("Basic " + Base64.getEncoder().encodeToString("svc:s3cret".getBytes(StandardCharsets.UTF_8)))
                    .equals(authorization) && body.contains("grant_type=client_credentials")
                    && body.contains("scope=orders.read");
            LoopbackServer.respond(exchange, ok ? 200 : 400, "application/json",
                    ok ? "{\"access_token\":\"oauth-token\",\"token_type\":\"Bearer\",\"expires_in\":300}" : "{}");
        });
        TokenSource source = OAuth2ClientCredentials.builder(URI.create(idp.url("/token")))
                .clientId("svc").clientSecret("s3cret").scope("orders.read").build();
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(api.baseUrl())
                .auth(Auth.tokens(source)).build()) {
            assertThat(client.get().uri("/me").retrieve().body(String.class)).isEqualTo("Bearer oauth-token");
            assertThat(client.get().uri("/me").retrieve().body(String.class)).isEqualTo("Bearer oauth-token");
        }
        assertThat(tokenCalls).hasValue(1);
    }

    @Test
    void customJsonLoginEndpoint() {
        idp.on("/login", exchange -> LoopbackServer.respond(exchange, 200, "application/json",
                "{\"data\":{\"session\":{\"token\":\"legacy-token\"},\"ttlMs\":\"60000\"}}"));
        TokenSource source = JsonTokenEndpoint.builder(URI.create(idp.url("/login")))
                .formField("user", "svc").formField("password", () -> "pw")
                .accessTokenPath("data.session.token")
                .expiresIn("data.ttlMs", ChronoUnit.MILLIS)
                .build();
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(api.baseUrl())
                .auth(Auth.tokens(source, TokenCacheOptions.defaults().header("Authorization", "Token ")))
                .build()) {
            assertThat(client.get().uri("/me").retrieve().body(String.class)).isEqualTo("Token legacy-token");
        }
    }

    @Test
    void tokenEndpointErrorsDoNotLeakTheResponse() {
        idp.respond("/token", 401, "application/json", "{\"error\":\"invalid_client\",\"secret\":\"leak\"}");
        TokenSource source = OAuth2ClientCredentials.builder(URI.create(idp.url("/token")))
                .clientId("svc").clientSecret("bad").build();
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(api.baseUrl())
                .auth(Auth.tokens(source)).build()) {
            assertThatThrownBy(() -> client.get().uri("/me").retrieve().body(String.class))
                    .isInstanceOf(AuthenticationException.class)
                    .satisfies(e -> assertThat(e.toString()).doesNotContain("leak").doesNotContain("bad"));
        }
    }

    /** Hands out "stale" first, then "fresh", counting fetches. */
    private static TokenSource staleThenFresh(AtomicInteger fetches) {
        return deadline -> AccessToken.of(fetches.incrementAndGet() == 1 ? "stale" : "fresh", Duration.ofMinutes(10));
    }

    private ReqHelmeClient tokenClient(TokenCacheOptions options, AtomicInteger fetches) {
        return ReqHelmeClient.builder().baseUrl(api.baseUrl())
                .auth(Auth.tokens(staleThenFresh(fetches), options)).build();
    }

    @Test
    void rejectedTokenIsRefreshedAndTheRequestRetriedByDefault() {
        AtomicInteger fetches = new AtomicInteger();
        try (ReqHelmeClient client = tokenClient(TokenCacheOptions.defaults(), fetches)) {
            assertThat(client.get().uri("/me").retrieve().body(String.class)).isEqualTo("Bearer fresh");
        }
        assertThat(fetches).hasValue(2);
    }

    @Test
    void refreshPolicyFailsTheRequestButTheNextOneUsesANewToken() {
        AtomicInteger fetches = new AtomicInteger();
        TokenCacheOptions options = TokenCacheOptions.defaults().onRejectedToken(RejectedTokenPolicy.REFRESH);
        try (ReqHelmeClient client = tokenClient(options, fetches)) {
            assertThatThrownBy(() -> client.get().uri("/me").retrieve().body(String.class))
                    .isInstanceOfSatisfying(HttpClientErrorException.class,
                            e -> assertThat(e.getStatus().value()).isEqualTo(401));
            assertThat(client.get().uri("/me").retrieve().body(String.class)).isEqualTo("Bearer fresh");
        }
        assertThat(fetches).hasValue(2);
    }

    @Test
    void failPolicyKeepsTheTokenAndFails() {
        AtomicInteger fetches = new AtomicInteger();
        TokenCacheOptions options = TokenCacheOptions.defaults().onRejectedToken(RejectedTokenPolicy.FAIL);
        try (ReqHelmeClient client = tokenClient(options, fetches)) {
            assertThatThrownBy(() -> client.get().uri("/me").retrieve().body(String.class))
                    .isInstanceOf(HttpClientErrorException.class);
            assertThatThrownBy(() -> client.get().uri("/me").retrieve().body(String.class))
                    .isInstanceOf(HttpClientErrorException.class);
        }
        assertThat(fetches).hasValue(1);
    }

    @Test
    void forbiddenCanCountAsARejectedToken() {
        AtomicInteger defaults = new AtomicInteger();
        try (ReqHelmeClient client = tokenClient(TokenCacheOptions.defaults(), defaults)) {
            assertThatThrownBy(() -> client.get().uri("/me-403").retrieve().body(String.class))
                    .isInstanceOf(HttpClientErrorException.class);
        }
        AtomicInteger fetches = new AtomicInteger();
        try (ReqHelmeClient client = tokenClient(TokenCacheOptions.defaults().rejectionStatuses(401, 403), fetches)) {
            assertThat(client.get().uri("/me-403").retrieve().body(String.class)).isEqualTo("Bearer fresh");
        }
        assertThat(fetches).hasValue(2);
    }

    @Test
    void rejectionStatusesMustBeClientErrors() {
        assertThatThrownBy(() -> TokenCacheOptions.defaults().rejectionStatuses(500))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TokenCacheOptions.defaults().rejectionStatuses(new int[0]))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

package io.github.reqhelme.client;

import io.github.reqhelme.client.error.ResponseTooLargeException;
import io.github.reqhelme.client.http.HttpStatus;
import io.github.reqhelme.client.http.ResponseEntity;
import io.github.reqhelme.client.transport.ProxySettings;
import io.github.reqhelme.client.transport.TlsSettings;
import io.github.reqhelme.client.transport.TransportOptions;
import io.github.reqhelme.core.exception.ReqHelmeConfigurationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.security.KeyStore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TransportSecurityTest {

    private LoopbackServer server;
    private LoopbackServer other;

    @BeforeEach
    void setUp() throws IOException {
        server = new LoopbackServer();
        other = new LoopbackServer();
    }

    @AfterEach
    void tearDown() {
        server.close();
        other.close();
    }

    private static com.sun.net.httpserver.HttpHandler redirectTo(int status, String location) {
        return exchange -> {
            exchange.getResponseHeaders().set("Location", location);
            exchange.sendResponseHeaders(status, -1);
        };
    }

    @Test
    void redirectsAreNotFollowedByDefault() {
        server.on("/old", redirectTo(302, "/new"));
        try (ReqHelmeClient client = ReqHelmeClient.create(server.baseUrl())) {
            ResponseEntity<Void> entity = client.get().uri("/old").retrieve().toBodilessEntity();
            assertThat(entity.status().value()).isEqualTo(302);
        }
    }

    @Test
    void sameOriginRedirectKeepsCredentials() {
        server.on("/old", redirectTo(301, "/new"));
        server.respond("/new", 200, "text/plain", "moved");
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .redirects(RedirectPolicy.standard()).build()) {
            String body = client.get().uri("/old").header("Authorization", "Bearer t").retrieve().body(String.class);
            assertThat(body).isEqualTo("moved");
            assertThat(server.lastRequest().header("Authorization")).isEqualTo("Bearer t");
        }
    }

    @Test
    void crossOriginRedirectDropsCredentials() {
        server.on("/old", redirectTo(302, other.url("/landing")));
        other.respond("/landing", 200, "text/plain", "elsewhere");
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .redirects(RedirectPolicy.standard().sensitiveHeaders("X-Api-Key")).build()) {
            String body = client.get().uri("/old")
                    .header("Authorization", "Bearer secret")
                    .header("X-Api-Key", "k")
                    .header("X-Trace", "keep")
                    .retrieve().body(String.class);
            assertThat(body).isEqualTo("elsewhere");
            LoopbackServer.Recorded landed = other.lastRequest();
            assertThat(landed.header("Authorization")).isNull();
            assertThat(landed.header("X-Api-Key")).isNull();
            assertThat(landed.header("X-Trace")).isEqualTo("keep");
        }
    }

    @Test
    void sameOriginPolicyStopsCrossOriginRedirects() {
        server.on("/old", redirectTo(302, other.url("/landing")));
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .redirects(RedirectPolicy.sameOrigin()).build()) {
            assertThat(client.get().uri("/old").retrieve().toBodilessEntity().status().value()).isEqualTo(302);
            assertThat(other.requests()).isEmpty();
        }
    }

    @Test
    void unsafeMethodsAreNotRedirectedByDefault() {
        server.on("/submit", redirectTo(307, "/elsewhere"));
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .redirects(RedirectPolicy.standard()).build()) {
            ResponseEntity<Void> entity = client.post().uri("/submit").body("payload").retrieve().toBodilessEntity();
            assertThat(entity.status().value()).isEqualTo(307);
        }
    }

    @Test
    void seeOtherSwitchesToGet() {
        server.on("/submit", redirectTo(303, "/result"));
        server.respond("/result", 200, "text/plain", "done");
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .redirects(RedirectPolicy.standard()).build()) {
            assertThat(client.post().uri("/submit").body("payload").retrieve().body(String.class)).isEqualTo("done");
            assertThat(server.lastRequest().method()).isEqualTo("GET");
            assertThat(server.lastRequest().body()).isEmpty();
        }
    }

    @Test
    void redirectLoopsStop() {
        server.on("/a", redirectTo(302, "/b"));
        server.on("/b", redirectTo(302, "/a"));
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .redirects(RedirectPolicy.standard()).build()) {
            HttpStatus status = client.get().uri("/a").retrieve().toBodilessEntity().status();
            assertThat(status.value()).isEqualTo(302);
            assertThat(server.requests()).hasSizeLessThanOrEqualTo(3);
        }
    }

    @Test
    void maxResponseBodySizeIsEnforced() {
        server.respond("/big", 200, "text/plain", "x".repeat(10_000));
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .maxResponseBodySize(1_000).build()) {
            assertThatThrownBy(() -> client.get().uri("/big").retrieve().body(String.class))
                    .isInstanceOf(ResponseTooLargeException.class);
        }
    }

    @Test
    void directProxySettingWorksForLoopback() {
        server.respond("/ok", 200, "text/plain", "ok");
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .proxy(ProxySettings.direct()).build()) {
            assertThat(client.get().uri("/ok").retrieve().body(String.class)).isEqualTo("ok");
        }
    }

    @Test
    void contradictoryTlsSettingsAreRejected() throws Exception {
        SSLContext context = SSLContext.getDefault();
        assertThatThrownBy(() -> ReqHelmeClient.builder()
                .ssl(tls -> tls.sslContext(context).verifyHostname(false)))
                .isInstanceOf(ReqHelmeConfigurationException.class);

        KeyStore empty = KeyStore.getInstance(KeyStore.getDefaultType());
        empty.load(null, null);
        assertThatThrownBy(() -> ReqHelmeClient.builder()
                .ssl(tls -> tls.sslContext(context).trustStore(empty)))
                .isInstanceOf(ReqHelmeConfigurationException.class);

        assertThatThrownBy(() -> ReqHelmeClient.builder()
                .ssl(tls -> tls.verifyCertificates(false).pins("sha256/AAAA")))
                .isInstanceOf(ReqHelmeConfigurationException.class);
    }

    @Test
    void tlsSettingsNeverPrintSecrets() throws Exception {
        KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
        store.load(null, null);
        TlsSettings tls = TlsSettings.defaults().keyStore(store, "p@ssw0rd".toCharArray());
        assertThat(tls.toString()).doesNotContain("p@ssw0rd");
        assertThat(ProxySettings.http("proxy.local", 8080).credentials("u", "pw".toCharArray()).toString())
                .doesNotContain("pw");
    }

    @Test
    void equalSettingsShareAndInsecureNeverEqualsSecure() {
        TransportOptions secure = TransportOptions.DEFAULTS.withMaxResponseBodyBytes(1024);
        TransportOptions insecure = secure.withTls(TlsSettings.defaults().verifyHostname(false));
        assertThat(secure).isEqualTo(TransportOptions.DEFAULTS.withMaxResponseBodyBytes(1024));
        assertThat(insecure).isNotEqualTo(secure);
    }

    @Test
    void customTransportCannotBeCombinedWithBuiltInOptions() {
        assertThatThrownBy(() -> ReqHelmeClient.builder()
                .transport(io.github.reqhelme.client.transport.jdk.JdkHttpTransport.shared())
                .connectTimeout(java.time.Duration.ofSeconds(1))
                .build())
                .isInstanceOf(ReqHelmeConfigurationException.class);
    }
}

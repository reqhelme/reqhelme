package io.github.reqhelme.client;

import io.github.reqhelme.client.auth.HmacRequestSigner;
import io.github.reqhelme.client.transport.CertificateReloader;
import io.github.reqhelme.core.exception.ReqHelmeConfigurationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SigningAndCertificatesTest {

    private static final byte[] KEY = "top-secret-key".getBytes(StandardCharsets.UTF_8);
    private static final String SIGNATURE = "X-Signature";
    private static final String TIMESTAMP = "X-Signature-Timestamp";
    private static final String DIGEST = "Content-Digest";
    private static final String JDK_TRUST_STORE_PASSWORD = "changeit";

    private LoopbackServer server;

    @BeforeEach
    void setUp() throws IOException {
        server = new LoopbackServer();
        server.respond("/orders", 201, "text/plain", "ok");
    }

    @AfterEach
    void tearDown() {
        server.close();
    }

    private HmacRequestSigner signer(String host) {
        return HmacRequestSigner.builder("key-1", () -> KEY).hosts(host)
                .clock(Clock.fixed(Instant.ofEpochSecond(1_800_000_000L), ZoneOffset.UTC)).build();
    }

    @Test
    void signsBodyMethodPathHostAndTime() throws Exception {
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .requestInterceptor(signer("127.0.0.1")).build()) {
            client.post().uri("/orders?x=1").body("{\"id\":7}").retrieve().toBodilessEntity();
        }
        LoopbackServer.Recorded request = server.lastRequest();
        String digest = "sha-256=:" + Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256")
                .digest(request.body())) + ":";
        assertThat(request.header(DIGEST)).isEqualTo(digest);
        assertThat(request.header(TIMESTAMP)).isEqualTo("1800000000");
        URI uri = URI.create(server.url("/orders?x=1"));
        String canonical = "POST\n/orders?x=1\n127.0.0.1:" + uri.getPort() + "\n1800000000\n" + digest;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(KEY, "HmacSHA256"));
        String expected = Base64.getEncoder().encodeToString(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        assertThat(request.header(SIGNATURE)).isEqualTo("keyId=\"key-1\",algorithm=\"hmac-sha256\",signature=\""
                + expected + "\"");
        assertThat(request.header(SIGNATURE)).doesNotContain("top-secret-key");
        assertThat(KEY).isEqualTo("top-secret-key".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void otherHostsAreNotSigned() {
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .requestInterceptor(signer("api.example.com")).build()) {
            client.post().uri("/orders").body("x").retrieve().toBodilessEntity();
        }
        assertThat(server.lastRequest().header(SIGNATURE)).isNull();
    }

    @Test
    void streamingBodiesAreRefusedUnlessAllowed() {
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .requestInterceptor(signer("127.0.0.1")).build()) {
            assertThatThrownBy(() -> client.post().uri("/orders")
                    .body(out -> out.write("streamed".getBytes(StandardCharsets.UTF_8)))
                    .retrieve().toBodilessEntity())
                    .isInstanceOf(ReqHelmeConfigurationException.class);
        }
    }

    @Test
    void reloadsChangedTrustStoreAndKeepsOldOneOnBadFile(@TempDir Path dir) throws Exception {
        Path jdkStore = Path.of(System.getProperty("java.home"), "lib", "security", "cacerts");
        Path store = dir.resolve("trust.p12");
        Files.copy(jdkStore, store);
        CertificateReloader reloader = CertificateReloader.builder()
                .trustStore(store, JDK_TRUST_STORE_PASSWORD::toCharArray)
                .build();
        assertThat(reloader.sslContext()).isNotNull();
        assertThat(reloader.reload()).isFalse();

        Path broken = dir.resolve("broken.tmp");
        Files.write(broken, new byte[]{1, 2, 3});
        Files.move(broken, store, StandardCopyOption.REPLACE_EXISTING);
        assertThat(reloader.reload()).isFalse();
        assertThat(reloader.lastError()).isPresent();

        Path fresh = dir.resolve("fresh.tmp");
        Files.copy(new ByteArrayInputStream(Files.readAllBytes(jdkStore)), fresh);
        Files.setLastModifiedTime(fresh, FileTime.from(Instant.now().plusSeconds(5)));
        Files.move(fresh, store, StandardCopyOption.REPLACE_EXISTING);
        assertThat(reloader.reload()).isTrue();
        assertThat(reloader.lastError()).isEmpty();
    }

    @Test
    void invalidStoreFailsAtBuild(@TempDir Path dir) throws IOException {
        Path store = dir.resolve("nothing.p12");
        Files.write(store, new byte[]{0});
        assertThatThrownBy(() -> CertificateReloader.builder()
                .trustStore(store, JDK_TRUST_STORE_PASSWORD::toCharArray).build())
                .isInstanceOf(IllegalStateException.class);
    }
}

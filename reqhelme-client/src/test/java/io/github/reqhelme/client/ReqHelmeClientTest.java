package io.github.reqhelme.client;

import io.github.reqhelme.client.convert.FormData;
import io.github.reqhelme.client.convert.TypeRef;
import io.github.reqhelme.client.error.HttpClientErrorException;
import io.github.reqhelme.client.error.HttpServerErrorException;
import io.github.reqhelme.client.error.HttpStatusException;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpStatus;
import io.github.reqhelme.client.http.MediaType;
import io.github.reqhelme.client.http.ResponseEntity;
import io.github.reqhelme.core.exception.ConversionException;
import io.github.reqhelme.core.exception.ReqHelmeConfigurationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReqHelmeClientTest {

    private LoopbackServer server;
    private ReqHelmeClient client;

    @BeforeEach
    void setUp() throws IOException {
        server = new LoopbackServer();
        client = ReqHelmeClient.create(server.baseUrl());
    }

    @AfterEach
    void tearDown() {
        client.close();
        server.close();
    }

    @Test
    void getStringWithAbsoluteUriAndNoConfiguration() {
        server.respond("/hello", 200, "text/plain; charset=utf-8", "hi ✓");
        String body = ReqHelmeClient.create().get().uri(server.url("/hello")).retrieve().body(String.class);
        assertThat(body).isEqualTo("hi ✓");
    }

    @Test
    void uriTemplateHeadersCookiesAndDefaults() {
        server.respond("/customers/42", 200, "text/plain", "ok");
        ReqHelmeClient configured = ReqHelmeClient.builder()
                .baseUrl(server.baseUrl())
                .defaultHeader("X-Default", "d")
                .defaultHeader("X-Removed", "r")
                .defaultCookie("session", "abc")
                .build();

        configured.get().uri("/customers/{id}", 42)
                .header("X-Request", "1")
                .removeHeader("X-Removed")
                .cookie("lang", "en")
                .ifNoneMatch("\"v1\"")
                .ifModifiedSince(ZonedDateTime.of(2026, 1, 2, 3, 4, 5, 0, ZoneOffset.UTC))
                .retrieve().body(String.class);

        LoopbackServer.Recorded request = server.lastRequest();
        assertThat(request.header("X-Default")).isEqualTo("d");
        assertThat(request.header("X-Request")).isEqualTo("1");
        assertThat(request.header("X-Removed")).isNull();
        assertThat(request.header("Cookie")).isEqualTo("session=abc; lang=en");
        assertThat(request.header("If-None-Match")).isEqualTo("\"v1\"");
        assertThat(request.header("If-Modified-Since")).isEqualTo("Fri, 02 Jan 2026 03:04:05 GMT");
    }

    @Test
    void defaultAcceptHeaderComesFromConverters() {
        server.respond("/text", 200, "text/plain", "x");
        client.get().uri("/text").retrieve().body(String.class);
        assertThat(server.lastRequest().header("Accept")).contains("text/plain");
    }

    @Test
    void postStringBytesAndForm() {
        server.respond("/echo", 200, "text/plain", "ok");

        client.post().uri("/echo").body("plain").retrieve().toBodilessEntity();
        assertThat(server.lastRequest().bodyAsString()).isEqualTo("plain");
        assertThat(server.lastRequest().header("Content-Type")).startsWith("text/plain");

        client.post().uri("/echo").body(new byte[]{1, 2, 3}).retrieve().toBodilessEntity();
        assertThat(server.lastRequest().body()).containsExactly(1, 2, 3);
        assertThat(server.lastRequest().header("Content-Type")).isEqualTo("application/octet-stream");

        client.post().uri("/echo").body(FormData.of("a", "1 2", "b", "&")).retrieve().toBodilessEntity();
        assertThat(server.lastRequest().bodyAsString()).isEqualTo("a=1+2&b=%26");
    }

    @Test
    void streamingBodyIsSentWithoutBuffering() {
        server.respond("/upload", 200, "text/plain", "ok");
        client.post().uri("/upload")
                .body(out -> {
                    for (int i = 0; i < 1000; i++) {
                        out.write("chunk-".getBytes(StandardCharsets.UTF_8));
                    }
                })
                .retrieve().toBodilessEntity();
        assertThat(server.lastRequest().body()).hasSize(6000);
    }

    @Test
    void clientAndServerErrorsAreTyped() {
        server.respond("/missing", 404, "application/problem+json", "{\"code\":\"NF\"}");
        server.respond("/broken", 503, "text/plain", "down");

        assertThatThrownBy(() -> client.get().uri("/missing").retrieve().body(String.class))
                .isInstanceOfSatisfying(HttpClientErrorException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getResponseBodyAsString()).isEqualTo("{\"code\":\"NF\"}");
                    assertThat(e.getMessage()).doesNotContain("NF");
                    assertThat(e.getRequestId()).isNotNull();
                });
        assertThatThrownBy(() -> client.get().uri("/broken").retrieve().toBodilessEntity())
                .isInstanceOf(HttpServerErrorException.class);
    }

    @Test
    void acceptedStatusIsNotAnError() {
        server.respond("/gone", 404, null, "");
        ResponseEntity<Void> entity = client.delete().uri("/gone").retrieve().acceptStatus(404).toBodilessEntity();
        assertThat(entity.status()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void requestStatusHandlerWinsOverDefault() {
        server.respond("/teapot", 418, "text/plain", "short and stout");
        ReqHelmeClient withDefault = client.mutate()
                .defaultStatusHandler(HttpStatus::isError, (req, res) -> {
                    throw new IllegalStateException("default");
                })
                .build();
        assertThatThrownBy(() -> withDefault.get().uri("/teapot").retrieve().body(String.class))
                .isInstanceOf(IllegalStateException.class).hasMessage("default");
        assertThatThrownBy(() -> withDefault.get().uri("/teapot").retrieve()
                .onStatus(s -> s.value() == 418, (req, res) -> {
                    throw new UnsupportedOperationException("request");
                })
                .body(String.class))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void unknownStatusIsPreserved() {
        server.respond("/odd", 299, "text/plain", "odd");
        ResponseEntity<String> entity = client.get().uri("/odd").retrieve().toEntity(String.class);
        assertThat(entity.status().value()).isEqualTo(299);
        assertThat(entity.body()).isEqualTo("odd");
    }

    @Test
    void emptyBodiesAreNullAndRequiredBodyFails() {
        server.respond("/empty", 204, null, "");
        assertThat(client.get().uri("/empty").retrieve().body(String.class)).isNull();
        assertThatThrownBy(() -> client.get().uri("/empty").retrieve().requiredBody(String.class))
                .isInstanceOf(ConversionException.class);
    }

    @Test
    void exchangeBypassesStatusHandlers() {
        server.respond("/err", 500, "text/plain", "boom");
        int status = client.get().uri("/err").exchange((request, response) -> response.status().value());
        assertThat(status).isEqualTo(500);

        HttpStatusException created = client.get().uri("/err")
                .exchange((request, response) -> response.createException());
        assertThat(created.getResponseBodyAsString()).isEqualTo("boom");
    }

    @Test
    void exchangeWithoutCloseHandsOverOwnership() throws Exception {
        server.respond("/stream", 200, "text/plain", "streamed");
        ConvertibleResponse response = client.get().uri("/stream").exchange((req, res) -> res, false);
        try (response) {
            assertThat(new String(response.body().readAllBytes(), StandardCharsets.UTF_8)).isEqualTo("streamed");
        }
    }

    @Test
    void genericTypeRefWithStringBody() {
        server.respond("/text", 200, "text/plain", "abc");
        String value = client.get().uri("/text").retrieve().body(new TypeRef<String>() { });
        assertThat(value).isEqualTo("abc");
    }

    @Test
    void interceptorsRunInOrderAndInitializersBeforeThem() {
        server.respond("/i", 200, "text/plain", "ok");
        List<String> order = new ArrayList<>();
        ReqHelmeClient intercepted = client.mutate()
                .requestInitializer(request -> request.headers().set("X-Init", "1"))
                .requestInterceptor((request, chain) -> {
                    order.add("first:" + request.headers().getFirst("X-Init"));
                    return chain.proceed(request.mutate().headers(request.headers().copy().set("X-First", "1")).build());
                })
                .requestInterceptor((request, chain) -> {
                    order.add("second:" + request.headers().getFirst("X-First"));
                    return chain.proceed(request);
                })
                .build();
        intercepted.get().uri("/i").retrieve().body(String.class);
        assertThat(order).containsExactly("first:1", "second:1");
        assertThat(server.lastRequest().header("X-First")).isEqualTo("1");
    }

    @Test
    void bufferedResponsesCanBeReadTwiceByInterceptors() {
        server.respond("/b", 200, "text/plain", "buffered");
        List<String> seen = new ArrayList<>();
        ReqHelmeClient buffering = client.mutate()
                .bufferContent((uri, method) -> true)
                .requestInterceptor((request, chain) -> {
                    var response = chain.proceed(request);
                    seen.add(new String(response.body().readAllBytes(), StandardCharsets.UTF_8));
                    return response;
                })
                .build();
        assertThat(buffering.get().uri("/b").retrieve().body(String.class)).isEqualTo("buffered");
        assertThat(seen).containsExactly("buffered");
    }

    @Test
    void apiVersionInsertion() {
        server.respond("/v", 200, "text/plain", "ok");
        ReqHelmeClient versioned = client.mutate()
                .apiVersionInserter(ApiVersionInserter.header("API-Version"))
                .defaultApiVersion("1.0")
                .build();
        versioned.get().uri("/v").retrieve().body(String.class);
        assertThat(server.lastRequest().header("API-Version")).isEqualTo("1.0");

        versioned.get().uri("/v").apiVersion("2.0").retrieve().body(String.class);
        assertThat(server.lastRequest().header("API-Version")).isEqualTo("2.0");

        assertThatThrownBy(() -> client.get().uri("/v").apiVersion("1").retrieve().body(String.class))
                .isInstanceOf(ReqHelmeConfigurationException.class);
    }

    @Test
    void nonHttpSchemesAreRejected() {
        assertThatThrownBy(() -> ReqHelmeClient.create().get().uri("file:///etc/passwd").retrieve().body(String.class))
                .isInstanceOf(ReqHelmeConfigurationException.class);
    }

    @Test
    void contentTypeAndAcceptCanBeSetExplicitly() {
        server.respond("/ct", 200, "text/plain", "ok");
        client.post().uri("/ct").contentType(MediaType.TEXT_PLAIN.withCharset(StandardCharsets.UTF_8))
                .accept(MediaType.TEXT_PLAIN).body("x").retrieve().body(String.class);
        assertThat(server.lastRequest().header(HttpHeaders.CONTENT_TYPE)).isEqualTo("text/plain;charset=UTF-8");
        assertThat(server.lastRequest().header(HttpHeaders.ACCEPT)).isEqualTo("text/plain");
    }
}

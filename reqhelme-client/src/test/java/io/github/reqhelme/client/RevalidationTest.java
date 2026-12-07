package io.github.reqhelme.client;

import io.github.reqhelme.client.cache.CachedResponse;
import io.github.reqhelme.client.cache.CachedResponseCodec;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.observe.RequestSummary;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RevalidationTest {

    private static final String TEXT = "text/plain";
    private static final String ETAG = "\"v1\"";
    private static final String LAST_MODIFIED = "Mon, 07 Dec 2026 05:00:00 GMT";
    private static final String NO_FRESHNESS = "max-age=0";

    private LoopbackServer server;
    private final AtomicInteger fullResponses = new AtomicInteger();
    private final AtomicInteger notModified = new AtomicInteger();
    private final List<RequestSummary> summaries = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        server = new LoopbackServer();
        server.on("/etag", exchange -> {
            exchange.getResponseHeaders().set(HttpHeaders.ETAG, ETAG);
            exchange.getResponseHeaders().set(HttpHeaders.CACHE_CONTROL, NO_FRESHNESS);
            if (ETAG.equals(exchange.getRequestHeaders().getFirst(HttpHeaders.IF_NONE_MATCH))) {
                notModified.incrementAndGet();
                exchange.sendResponseHeaders(304, -1);
                return;
            }
            fullResponses.incrementAndGet();
            LoopbackServer.respond(exchange, 200, TEXT, "body-" + fullResponses.get());
        });
        server.on("/dated", exchange -> {
            exchange.getResponseHeaders().set(HttpHeaders.LAST_MODIFIED, LAST_MODIFIED);
            exchange.getResponseHeaders().set(HttpHeaders.CACHE_CONTROL, NO_FRESHNESS);
            if (LAST_MODIFIED.equals(exchange.getRequestHeaders().getFirst(HttpHeaders.IF_MODIFIED_SINCE))) {
                notModified.incrementAndGet();
                exchange.sendResponseHeaders(304, -1);
                return;
            }
            fullResponses.incrementAndGet();
            LoopbackServer.respond(exchange, 200, TEXT, "dated");
        });
    }

    @AfterEach
    void tearDown() {
        server.close();
    }

    private ReqHelmeClient client() {
        return ReqHelmeClient.builder().baseUrl(server.baseUrl()).observer(summaries::add).build();
    }

    @Test
    void staleEntryWithEtagIsRevalidated() {
        try (ReqHelmeClient client = client()) {
            assertThat(client.get().uri("/etag").cache(Duration.ofMinutes(5)).retrieve().body(String.class))
                    .isEqualTo("body-1");
            assertThat(client.get().uri("/etag").cache(Duration.ofMinutes(5)).retrieve().body(String.class))
                    .isEqualTo("body-1");
        }
        assertThat(fullResponses).hasValue(1);
        assertThat(notModified).hasValue(1);
        assertThat(summaries.get(1).source()).isEqualTo(RequestSummary.Source.REVALIDATED);
        assertThat(summaries.get(1).status()).isEqualTo(200);
    }

    @Test
    void lastModifiedIsUsedWithoutEtag() {
        try (ReqHelmeClient client = client()) {
            client.get().uri("/dated").cache(Duration.ofMinutes(5)).retrieve().body(String.class);
            assertThat(client.get().uri("/dated").cache(Duration.ofMinutes(5)).retrieve().body(String.class))
                    .isEqualTo("dated");
        }
        assertThat(notModified).hasValue(1);
    }

    @Test
    void callerConditionalHeadersAreLeftAlone() {
        try (ReqHelmeClient client = client()) {
            client.get().uri("/etag").cache(Duration.ofMinutes(5)).retrieve().body(String.class);
            client.get().uri("/etag").cache(Duration.ofMinutes(5)).ifNoneMatch("\"other\"").retrieve()
                    .body(String.class);
        }
        assertThat(fullResponses).hasValue(2);
        assertThat(notModified).hasValue(0);
    }

    @Test
    void codecRoundTripsEntries() {
        HttpHeaders headers = new HttpHeaders().set(HttpHeaders.ETAG, ETAG).add("X-Multi", "a").add("X-Multi", "b");
        CachedResponse entry = new CachedResponse(200, headers, "payload".getBytes(), Instant.parse(
                "2026-12-07T05:00:00Z"), Duration.ofSeconds(30), Map.of("accept-language", "az"));
        CachedResponse decoded = CachedResponseCodec.decode(CachedResponseCodec.encode(entry));
        assertThat(decoded.status()).isEqualTo(200);
        assertThat(decoded.headers().get("X-Multi")).containsExactly("a", "b");
        assertThat(decoded.body()).isEqualTo("payload".getBytes());
        assertThat(decoded.storedAt()).isEqualTo(entry.storedAt());
        assertThat(decoded.freshFor()).isEqualTo(entry.freshFor());
        assertThat(decoded.varyValues()).isEqualTo(entry.varyValues());
    }

    @Test
    void codecRejectsForeignData() {
        assertThatThrownBy(() -> CachedResponseCodec.decode(new byte[]{1, 2, 3}))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

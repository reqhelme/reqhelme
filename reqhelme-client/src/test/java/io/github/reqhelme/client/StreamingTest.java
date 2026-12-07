package io.github.reqhelme.client;

import com.sun.net.httpserver.HttpExchange;
import io.github.reqhelme.client.error.HttpStatusException;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.stream.EventStream;
import io.github.reqhelme.client.stream.NdJson;
import io.github.reqhelme.client.stream.ServerSentEvent;
import io.github.reqhelme.client.stream.ServerSentEvents;
import io.github.reqhelme.client.stream.StreamFormatException;
import io.github.reqhelme.client.stream.StreamLimits;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import io.github.reqhelme.core.exception.TimeoutKind;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StreamingTest {

    private static final String SSE = "text/event-stream";
    private static final String NDJSON = "application/x-ndjson";

    private LoopbackServer server;
    private ReqHelmeClient client;

    @BeforeEach
    void setUp() throws IOException {
        server = new LoopbackServer();
        client = ReqHelmeClient.builder().baseUrl(server.baseUrl()).timeout(Duration.ofSeconds(10)).build();
    }

    @AfterEach
    void tearDown() {
        client.close();
        server.close();
    }

    private static void stream(HttpExchange exchange, String contentType, long pauseMillis, String... chunks)
            throws IOException {
        exchange.getResponseHeaders().set(HttpHeaders.CONTENT_TYPE, contentType);
        exchange.sendResponseHeaders(200, 0);
        OutputStream out = exchange.getResponseBody();
        for (String chunk : chunks) {
            LoopbackServer.sleep(pauseMillis);
            out.write(chunk.getBytes(StandardCharsets.UTF_8));
            out.flush();
        }
        out.close();
    }

    @Test
    void parsesServerSentEvents() {
        server.on("/events", exchange -> stream(exchange, SSE, 0,
                "﻿: keep-alive\n",
                "id: 1\nevent: price\ndata: {\"p\":1}\n\n",
                "data: line one\r\ndata: line two\r\n\r\n",
                "retry: 2500\nid: 7\ndata:no-space\n\n",
                "data: unterminated at end"));
        List<ServerSentEvent> events = new ArrayList<>();
        try (EventStream<ServerSentEvent> stream = ServerSentEvents.open(client.get().uri("/events"))) {
            stream.forEach(events::add);
            assertThat(stream.lastEventId()).isEqualTo("7");
            assertThat(stream.retry()).isEqualTo(Duration.ofMillis(2500));
        }
        assertThat(events).hasSize(3);
        assertThat(events.get(0)).isEqualTo(new ServerSentEvent("1", "price", "{\"p\":1}", null));
        assertThat(events.get(1).data()).isEqualTo("line one\nline two");
        assertThat(events.get(1).event()).isEqualTo(ServerSentEvent.DEFAULT_EVENT);
        assertThat(events.get(1).id()).isEqualTo("1");
        assertThat(events.get(2).data()).isEqualTo("no-space");
        assertThat(server.lastRequest().header(HttpHeaders.ACCEPT)).contains(SSE);
    }

    @Test
    void firstEventTimeout() {
        // The JDK test server sends headers only with the first bytes, so a comment goes out first;
        // comments are not events, so the first-event limit still applies.
        server.on("/silent", exchange -> {
            exchange.getResponseHeaders().set(HttpHeaders.CONTENT_TYPE, SSE);
            exchange.sendResponseHeaders(200, 0);
            OutputStream out = exchange.getResponseBody();
            out.write(": open\n".getBytes(StandardCharsets.UTF_8));
            out.flush();
            LoopbackServer.sleep(2_000);
            out.write("data: late\n\n".getBytes(StandardCharsets.UTF_8));
            out.close();
        });
        long start = System.nanoTime();
        try (EventStream<ServerSentEvent> stream = ServerSentEvents.open(client.get().uri("/silent"),
                StreamLimits.DEFAULTS.withFirstEvent(Duration.ofMillis(200)))) {
            assertThatThrownBy(stream::hasNext).isInstanceOfSatisfying(ReqHelmeTimeoutException.class,
                    e -> assertThat(e.getKind()).isEqualTo(TimeoutKind.STREAM_FIRST_EVENT));
        }
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
    }

    @Test
    void idleTimeoutKeepsDeliveredEvents() {
        server.on("/stall", exchange -> {
            exchange.getResponseHeaders().set(HttpHeaders.CONTENT_TYPE, SSE);
            exchange.sendResponseHeaders(200, 0);
            OutputStream out = exchange.getResponseBody();
            out.write("data: a\n\ndata: b\n\n".getBytes(StandardCharsets.UTF_8));
            out.flush();
            LoopbackServer.sleep(3_000);
            out.close();
        });
        List<String> seen = new ArrayList<>();
        try (EventStream<ServerSentEvent> stream = ServerSentEvents.open(client.get().uri("/stall"),
                StreamLimits.DEFAULTS.withIdle(Duration.ofMillis(300)))) {
            assertThatThrownBy(() -> stream.forEach(e -> seen.add(e.data())))
                    .isInstanceOfSatisfying(ReqHelmeTimeoutException.class,
                            e -> assertThat(e.getKind()).isEqualTo(TimeoutKind.STREAM_IDLE));
            assertThat(stream.itemCount()).isEqualTo(2);
        }
        assertThat(seen).containsExactly("a", "b");
    }

    @Test
    void commentsCountAsActivity() {
        server.on("/heartbeat", exchange -> stream(exchange, SSE, 150, ": ping\n", ": ping\n", ": ping\n",
                "data: done\n\n"));
        try (EventStream<ServerSentEvent> stream = ServerSentEvents.open(client.get().uri("/heartbeat"),
                StreamLimits.DEFAULTS.withFirstEvent(Duration.ofSeconds(5)).withIdle(Duration.ofMillis(400)))) {
            assertThat(stream.next().data()).isEqualTo("done");
        }
    }

    @Test
    void oversizedEventFails() {
        server.on("/big", exchange -> stream(exchange, SSE, 0, "data: " + "x".repeat(5_000) + "\n\n"));
        try (EventStream<ServerSentEvent> stream = ServerSentEvents.open(client.get().uri("/big"),
                StreamLimits.DEFAULTS.withMaxEventBytes(1_024))) {
            assertThatThrownBy(stream::next).isInstanceOf(StreamFormatException.class);
        }
    }

    @Test
    void wrongContentTypeAndErrorStatusFailBeforeReading() {
        server.respond("/html", 200, "text/html", "<p>no</p>");
        server.respond("/missing", 404, "text/plain", "nope");
        assertThatThrownBy(() -> ServerSentEvents.open(client.get().uri("/html")))
                .isInstanceOf(StreamFormatException.class);
        assertThatThrownBy(() -> ServerSentEvents.open(client.get().uri("/missing")))
                .isInstanceOf(HttpStatusException.class);
    }

    @Test
    void closingEarlyStopsTheStream() {
        server.on("/endless", exchange -> {
            exchange.getResponseHeaders().set(HttpHeaders.CONTENT_TYPE, SSE);
            exchange.sendResponseHeaders(200, 0);
            OutputStream out = exchange.getResponseBody();
            try {
                for (int i = 0; i < 1_000; i++) {
                    out.write(("data: " + i + "\n\n").getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    LoopbackServer.sleep(10);
                }
            } catch (IOException expected) {
                // client went away
            }
        });
        EventStream<ServerSentEvent> stream = ServerSentEvents.open(client.get().uri("/endless"));
        assertThat(stream.next().data()).isEqualTo("0");
        stream.close();
        assertThat(stream.hasNext()).isFalse();
    }

    @Test
    void readsNdJsonLines() {
        server.on("/lines", exchange -> stream(exchange, NDJSON, 0, "{\"n\":1}\n", "\n{\"n\":2}\r\n", "{\"n\":3}"));
        try (EventStream<String> lines = NdJson.open(client.get().uri("/lines"), line -> line)) {
            assertThat(lines.stream().toList()).containsExactly("{\"n\":1}", "{\"n\":2}", "{\"n\":3}");
        }
    }

    @Test
    void ndJsonDecoderFailureEndsStream() {
        server.on("/bad-lines", exchange -> stream(exchange, NDJSON, 0, "1\n", "oops\n"));
        try (EventStream<Integer> numbers = NdJson.open(client.get().uri("/bad-lines"), Integer::valueOf)) {
            assertThat(numbers.next()).isEqualTo(1);
            assertThatThrownBy(numbers::next).isInstanceOf(StreamFormatException.class);
        }
    }
}

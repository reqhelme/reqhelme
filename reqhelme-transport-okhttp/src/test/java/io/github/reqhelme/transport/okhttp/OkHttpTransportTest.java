package io.github.reqhelme.transport.okhttp;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.error.HttpServerErrorException;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.resilience.RetryPolicy;
import io.github.reqhelme.client.transport.ProxySettings;
import io.github.reqhelme.client.transport.TransportOptions;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import io.github.reqhelme.core.exception.TransportException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OkHttpTransportTest {

    private static final String TEXT = "text/plain";
    private static final String METHOD_HEADER = "X-Method";

    private HttpServer server;
    private OkHttpTransport transport;
    private final AtomicInteger flakyCalls = new AtomicInteger();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 1024);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/echo", exchange -> {
            byte[] body = exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().set(METHOD_HEADER, exchange.getRequestMethod());
            respond(exchange, 200, body);
        });
        server.createContext("/slow", exchange -> {
            sleep(3_000);
            respond(exchange, 200, "late".getBytes(StandardCharsets.UTF_8));
        });
        server.createContext("/trickle", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                for (int i = 0; i < 20; i++) {
                    out.write('x');
                    out.flush();
                    sleep(100);
                }
            } catch (IOException ignored) {
                // client gave up
            }
        });
        server.createContext("/flaky", exchange -> respond(exchange, flakyCalls.incrementAndGet() == 1 ? 503 : 200,
                "ok".getBytes(StandardCharsets.UTF_8)));
        server.createContext("/redirect", exchange -> {
            exchange.getResponseHeaders().set(HttpHeaders.LOCATION, "/echo");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.start();
        transport = OkHttpTransport.create(TransportOptions.DEFAULTS);
    }

    @AfterEach
    void tearDown() {
        transport.close();
        server.stop(0);
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private ReqHelmeClient.Builder client() {
        return ReqHelmeClient.builder().transport(transport).baseUrl(baseUrl());
    }

    private static void respond(HttpExchange exchange, int status, byte[] body) throws IOException {
        exchange.getResponseHeaders().set(HttpHeaders.CONTENT_TYPE, TEXT);
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0) {
            exchange.getResponseBody().write(body);
        }
        exchange.close();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void sendsBodiesAndReadsResponses() {
        try (ReqHelmeClient client = client().build()) {
            assertThat(client.post().uri("/echo").body("hello").retrieve().body(String.class)).isEqualTo("hello");
            assertThat(client.post().uri("/echo").body(out -> out.write("streamed".getBytes(StandardCharsets.UTF_8)))
                    .retrieve().body(String.class)).isEqualTo("streamed");
            assertThat(client.post().uri("/echo").retrieve().toEntity(String.class).headers().getFirst(METHOD_HEADER))
                    .isEqualTo("POST");
        }
    }

    @Test
    void totalDeadlineBoundsWaitingAndTrickleBodies() {
        try (ReqHelmeClient client = client().timeout(Duration.ofMillis(400)).build()) {
            long start = System.nanoTime();
            assertThatThrownBy(() -> client.get().uri("/slow").retrieve().body(String.class))
                    .isInstanceOf(ReqHelmeTimeoutException.class);
            assertThatThrownBy(() -> client.get().uri("/trickle").retrieve().body(String.class))
                    .isInstanceOf(ReqHelmeTimeoutException.class);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
        }
    }

    @Test
    void cancellationAbortsTheCall() {
        try (ReqHelmeClient client = client().build()) {
            CompletableFuture<String> future = client.get().uri("/slow").retrieve().bodyAsync(String.class);
            sleep(200);
            future.cancel(true);
            assertThat(future).isCancelled();
        }
    }

    @Test
    void retriesAndRedirectsStayWithReqHelme() {
        try (ReqHelmeClient client = client().retry(RetryPolicy.defaults()).build()) {
            assertThat(client.get().uri("/flaky").retrieve().body(String.class)).isEqualTo("ok");
            assertThat(flakyCalls).hasValue(2);
            assertThat(client.get().uri("/redirect").retrieve().toEntity(String.class).status().value())
                    .isEqualTo(302);
        }
        try (ReqHelmeClient client = client().build()) {
            flakyCalls.set(0);
            assertThatThrownBy(() -> client.get().uri("/flaky").retrieve().body(String.class))
                    .isInstanceOf(HttpServerErrorException.class);
        }
    }

    @Test
    void connectionRefusedIsNotSent() throws IOException {
        int port;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = socket.getLocalPort();
        }
        try (ReqHelmeClient client = ReqHelmeClient.builder().transport(transport).build()) {
            assertThatThrownBy(() -> client.get().uri("http://127.0.0.1:" + port + "/").retrieve().body(String.class))
                    .isInstanceOfSatisfying(TransportException.class,
                            e -> assertThat(e.getKind()).isEqualTo(TransportException.Kind.CONNECT));
        }
    }

    @Test
    void reportsCapabilities() {
        assertThat(transport.capabilities().name()).isEqualTo("okhttp");
        assertThat(transport.capabilities().activeCancellation()).isTrue();
    }

    @Test
    void closedTransportRejectsCalls() {
        transport.close();
        try (ReqHelmeClient client = client().build()) {
            assertThatThrownBy(() -> client.get().uri("/echo").retrieve().body(String.class))
                    .isInstanceOf(RuntimeException.class);
        }
    }

    @Test
    void directProxySettingConnectsWithoutAProxy() {
        try (OkHttpTransport direct = OkHttpTransport.create(TransportOptions.DEFAULTS.withProxy(ProxySettings.direct()));
             ReqHelmeClient client = ReqHelmeClient.builder().transport(direct).baseUrl(baseUrl()).build()) {
            assertThat(client.post().uri("/echo").body("direct").retrieve().body(String.class)).isEqualTo("direct");
        }
    }
}

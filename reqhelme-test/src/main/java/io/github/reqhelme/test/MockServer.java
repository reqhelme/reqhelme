package io.github.reqhelme.test;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.client.http.MediaType;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Serves the stubs of a {@link MockHttp} on a loopback port, so tests can exercise real sockets:
 * connection pooling, actual wire delays, slow bodies, dropped connections and clients other than
 * ReqHelme. Stubs, sequences, verification and the request log are shared with the in-memory mode.
 *
 * <pre>{@code
 * MockHttp mock = MockHttp.create();
 * mock.on(HttpMethod.GET, "/orders/{id}").respond(MockResponse.json(200, "{\"id\":7}"));
 * try (MockServer server = mock.startServer()) {
 *     ReqHelmeClient client = ReqHelmeClient.create(server.baseUrl());
 *     ...
 * }
 * }</pre>
 *
 * <p>Requests that match no stub get {@code 501 Not Implemented} with the mismatch described in the
 * body and are listed in {@link MockHttp#unmatchedRequests()}; nothing is forwarded anywhere. Faults
 * are simulated on the wire: {@code CONNECTION_REFUSED} and {@code CONNECTION_RESET} close the
 * connection without a response, {@code NO_RESPONSE} holds it until the server stops.
 *
 * <p>Binds to the loopback address only. Thread-safe; close it to free the port.
 */
public final class MockServer implements AutoCloseable {

    private static final int NOT_IMPLEMENTED = 501;
    private static final int BACKLOG = 1024;
    private static final long NO_BODY = -1;
    private static final long CHUNKED = 0;
    private static final String SCHEME = "http://";

    private final MockHttp mock;
    private final HttpServer server;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private volatile boolean stopped;

    private MockServer(MockHttp mock) throws IOException {
        this.mock = mock;
        this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), BACKLOG);
        server.setExecutor(executor);
        server.createContext("/", this::handle);
        server.start();
    }

    static MockServer start(MockHttp mock) {
        try {
            return new MockServer(mock);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not start mock server", e);
        }
    }

    /** {@code http://127.0.0.1:<port>} */
    public String baseUrl() {
        InetSocketAddress address = server.getAddress();
        return SCHEME + address.getAddress().getHostAddress() + ':' + address.getPort();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    /** The mock whose stubs this server serves. */
    public MockHttp mock() {
        return mock;
    }

    @Override
    public void close() {
        stopped = true;
        server.stop(0);
        executor.shutdownNow();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            byte[] body = exchange.getRequestBody().readAllBytes();
            HttpHeaders headers = new HttpHeaders();
            for (Map.Entry<String, List<String>> header : exchange.getRequestHeaders().entrySet()) {
                headers.addAll(header.getKey(), header.getValue());
            }
            URI uri = URI.create(baseUrl() + exchange.getRequestURI().toString());
            RecordedRequest recorded = new RecordedRequest(HttpMethod.valueOf(exchange.getRequestMethod()), uri,
                    headers.readOnly(), body);
            MockResponse response = mock.resolve(recorded);
            if (response == null) {
                byte[] message = mock.mismatchMessage(recorded).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set(HttpHeaders.CONTENT_TYPE, MediaType.TEXT_PLAIN.toString());
                exchange.sendResponseHeaders(NOT_IMPLEMENTED, message.length);
                exchange.getResponseBody().write(message);
                return;
            }
            sleep(response.delay());
            if (response.fault() != null) {
                if (response.fault() == MockFault.NO_RESPONSE) {
                    while (!stopped && sleep(Duration.ofMillis(100))) {
                        // hold the connection open until the server stops
                    }
                }
                // closing without a response is what a refused or reset connection looks like here
                return;
            }
            response.headers().forEach((name, values) -> exchange.getResponseHeaders().put(name, values));
            byte[] content = response.body();
            if (content.length == 0) {
                exchange.sendResponseHeaders(response.status(), NO_BODY);
                return;
            }
            if (response.trickleInterval() == null) {
                exchange.sendResponseHeaders(response.status(), content.length);
                exchange.getResponseBody().write(content);
                return;
            }
            exchange.sendResponseHeaders(response.status(), CHUNKED);
            OutputStream out = exchange.getResponseBody();
            for (byte b : content) {
                out.write(b);
                out.flush();
                if (!sleep(response.trickleInterval())) {
                    return;
                }
            }
        } finally {
            exchange.close();
        }
    }

    /** Sleeps; {@code false} if interrupted (server stopping). */
    private static boolean sleep(Duration duration) {
        if (duration == null || duration.isZero()) {
            return true;
        }
        try {
            Thread.sleep(duration);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}

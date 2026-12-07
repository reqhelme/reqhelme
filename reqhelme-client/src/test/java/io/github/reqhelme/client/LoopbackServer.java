package io.github.reqhelme.client;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

/** Real-socket test server on 127.0.0.1 with an ephemeral port. */
final class LoopbackServer implements AutoCloseable {

    record Recorded(String method, String path, String query, Map<String, List<String>> headers, byte[] body) {
        String bodyAsString() {
            return new String(body, StandardCharsets.UTF_8);
        }

        String header(String name) {
            for (Map.Entry<String, List<String>> e : headers.entrySet()) {
                if (e.getKey().equalsIgnoreCase(name)) {
                    return String.join(", ", e.getValue());
                }
            }
            return null;
        }
    }

    /** Concurrency tests open hundreds of connections at once; the OS default backlog refuses some. */
    private static final int BACKLOG = 1024;

    private final HttpServer server;
    private final Map<String, HttpHandler> handlers = new ConcurrentHashMap<>();
    private final List<Recorded> requests = new CopyOnWriteArrayList<>();

    LoopbackServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), BACKLOG);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            byte[] body = exchange.getRequestBody().readAllBytes();
            requests.add(new Recorded(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                    exchange.getRequestURI().getRawQuery(), Map.copyOf(exchange.getRequestHeaders()), body));
            HttpHandler handler = handlers.get(exchange.getRequestURI().getPath());
            try {
                if (handler == null) {
                    respond(exchange, 404, "text/plain", "no handler");
                } else {
                    handler.handle(exchange);
                }
            } catch (IOException ignored) {
                // client went away (cancellation tests)
            } finally {
                exchange.close();
            }
        });
        server.start();
    }

    String url(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    String baseUrl() {
        return url("");
    }

    LoopbackServer on(String path, HttpHandler handler) {
        handlers.put(path, handler);
        return this;
    }

    LoopbackServer respond(String path, int status, String contentType, String body) {
        return on(path, exchange -> respond(exchange, status, contentType, body));
    }

    List<Recorded> requests() {
        return requests;
    }

    Recorded lastRequest() {
        return requests.getLast();
    }

    static void respond(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        if (contentType != null) {
            exchange.getResponseHeaders().set("Content-Type", contentType);
        }
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }
    }

    /** Sends headers immediately, then one byte every {@code intervalMillis} for {@code totalBytes}. */
    static HttpHandler trickle(int totalBytes, long intervalMillis) {
        return exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "text/plain");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                for (int i = 0; i < totalBytes; i++) {
                    out.write('x');
                    out.flush();
                    sleep(intervalMillis);
                }
            }
        };
    }

    static HttpHandler delayedHeaders(long delayMillis, String body) {
        return exchange -> {
            sleep(delayMillis);
            respond(exchange, 200, "text/plain", body);
        };
    }

    static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}

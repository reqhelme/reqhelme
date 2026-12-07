package io.github.reqhelme.benchmarks;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Loopback server for benchmarks: fixed small/large bodies and a slow endpoint. */
final class LocalServer implements AutoCloseable {

    static final String SMALL = "/small";
    static final String LARGE = "/large";
    static final String SLOW = "/slow";
    static final int LARGE_BYTES = 256 * 1024;
    private static final int BACKLOG = 4096;
    private static final long SLOW_MILLIS = 10_000;

    private final HttpServer server;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    LocalServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), BACKLOG);
        server.setExecutor(executor);
        byte[] small = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
        byte[] large = new byte[LARGE_BYTES];
        Arrays.fill(large, (byte) 'x');
        server.createContext(SMALL, exchange -> respond(exchange, small));
        server.createContext(LARGE, exchange -> respond(exchange, large));
        server.createContext(SLOW, exchange -> {
            try {
                Thread.sleep(SLOW_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            respond(exchange, small);
        });
        server.start();
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static void respond(HttpExchange exchange, byte[] body) throws IOException {
        exchange.getRequestBody().readAllBytes();
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        } catch (IOException ignored) {
            // client went away
        }
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }
}

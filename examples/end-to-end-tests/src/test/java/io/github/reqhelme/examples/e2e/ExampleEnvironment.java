package io.github.reqhelme.examples.e2e;

import io.github.reqhelme.examples.demo.DemoApplication;
import io.github.reqhelme.examples.downstream.DownstreamApplication;
import io.github.reqhelme.examples.downstream.config.FaultSocketServer;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/**
 * Both example applications on free ports, plus a plain JDK client for calling them. The tests talk
 * to the demo service over HTTP like any user would; they never call ReqHelme directly.
 */
final class ExampleEnvironment implements AutoCloseable {

    private static final String LOCAL_PORT = "local.server.port";
    private static final Duration CALL_TIMEOUT = Duration.ofSeconds(30);

    private final ConfigurableApplicationContext downstream;
    private final ConfigurableApplicationContext demo;
    private final String downstreamUrl;
    private final String demoUrl;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final JsonMapper json = JsonMapper.builder().build();

    ExampleEnvironment() {
        downstream = DownstreamApplication.start("--server.port=0", "--downstream.fault-port=0");
        downstreamUrl = "http://localhost:" + downstream.getEnvironment().getProperty(LOCAL_PORT);
        int faultPort = downstream.getBean(FaultSocketServer.class).port();
        demo = DemoApplication.start("--server.port=0",
                "--external.downstream.base-url=" + downstreamUrl,
                "--external.downstream.fault-url=http://localhost:" + faultPort);
        demoUrl = "http://localhost:" + demo.getEnvironment().getProperty(LOCAL_PORT);
    }

    record Reply(int status, Map<String, Object> body, long elapsedMs) {

        @SuppressWarnings("unchecked")
        Map<String, Object> value() {
            return (Map<String, Object>) body.get("value");
        }
    }

    Reply demo(String method, String path) {
        return call(demoUrl, method, path);
    }

    Reply get(String path) {
        return demo("GET", path);
    }

    Reply downstream(String method, String path) {
        return call(downstreamUrl, method, path);
    }

    void resetDownstream() {
        downstream("POST", "/scenario/reset");
    }

    void downstreamMode(String key, String value) {
        send(downstreamUrl, "PUT", "/scenario/modes/" + key, value);
    }

    int counter(String name) {
        Object value = downstream("GET", "/scenario/counters").body().get(name);
        return value == null ? 0 : ((Number) value).intValue();
    }

    private Reply call(String base, String method, String path) {
        return send(base, method, path, null);
    }

    @SuppressWarnings("unchecked")
    private Reply send(String base, String method, String path, String body) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(base + path)).timeout(CALL_TIMEOUT)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body))
                .build();
        long start = System.nanoTime();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            long elapsed = (System.nanoTime() - start) / 1_000_000;
            Map<String, Object> parsed = response.body() == null || response.body().isBlank() ? Map.of()
                    : json.readValue(response.body(), Map.class);
            return new Reply(response.statusCode(), parsed, elapsed);
        } catch (IOException e) {
            throw new IllegalStateException("Call failed: " + method + " " + path, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void close() {
        demo.close();
        downstream.close();
    }
}

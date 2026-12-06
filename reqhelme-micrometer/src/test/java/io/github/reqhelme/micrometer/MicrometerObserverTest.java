package io.github.reqhelme.micrometer;

import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.github.reqhelme.client.ReqHelmeClient;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;

import static org.assertj.core.api.Assertions.assertThat;

class MicrometerObserverTest {

    @Test
    void recordsTimerWithTemplateTagsOnly() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        try (ReqHelmeClient client = ReqHelmeClient.builder()
                .name("customers")
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .observer(MicrometerObserver.create(registry))
                .build()) {
            client.get().uri("/customers/{id}", 42).retrieve().toBodilessEntity();
            client.get().uri("/customers/{id}", 43).retrieve().toBodilessEntity();
        } finally {
            server.stop(0);
        }
        Timer timer = registry.get(MicrometerObserver.DEFAULT_NAME)
                .tags("client", "customers", "uri", "/customers/{id}", "status", "204", "outcome", "SUCCESS")
                .timer();
        assertThat(timer.count()).isEqualTo(2);
        assertThat(registry.getMeters()).hasSize(1);
    }
}

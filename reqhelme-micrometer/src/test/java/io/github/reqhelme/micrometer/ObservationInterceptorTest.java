package io.github.reqhelme.micrometer;

import com.sun.net.httpserver.HttpServer;
import io.github.reqhelme.client.ReqHelmeClient;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.observation.transport.RequestReplySenderContext;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

class ObservationInterceptorTest {

    @Test
    void observesExchangeAndPropagatesHeaders() throws Exception {
        List<String> received = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            received.add(String.valueOf(exchange.getRequestHeaders().getFirst("traceparent")));
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();

        List<Observation.Context> stopped = new CopyOnWriteArrayList<>();
        ObservationRegistry registry = ObservationRegistry.create();
        registry.observationConfig().observationHandler(new ObservationHandler<>() {
            @Override
            public void onStart(Observation.Context context) {
                if (context instanceof RequestReplySenderContext<?, ?> sender) {
                    @SuppressWarnings("unchecked")
                    RequestReplySenderContext<Object, ?> typed = (RequestReplySenderContext<Object, ?>) sender;
                    typed.getSetter().set(typed.getCarrier(), "traceparent", "00-test-01");
                }
            }

            @Override
            public void onStop(Observation.Context context) {
                stopped.add(context);
            }

            @Override
            public boolean supportsContext(Observation.Context context) {
                return true;
            }
        });

        try (ReqHelmeClient client = ReqHelmeClient.builder()
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .requestInterceptor(ObservationInterceptor.create(registry))
                .build()) {
            client.get().uri("/orders/{id}", 7).retrieve().toBodilessEntity();
        } finally {
            server.stop(0);
        }

        assertThat(received).containsExactly("00-test-01");
        assertThat(stopped).hasSize(1);
        Observation.Context context = stopped.getFirst();
        assertThat(context.getName()).isEqualTo(ObservationInterceptor.DEFAULT_NAME);
        assertThat(context.getLowCardinalityKeyValue("uri").getValue()).isEqualTo("/orders/{id}");
        assertThat(context.getLowCardinalityKeyValue("status").getValue()).isEqualTo("204");
        assertThat(context.getLowCardinalityKeyValue("outcome").getValue()).isEqualTo("SUCCESS");
    }
}

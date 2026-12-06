package io.github.reqhelme.jackson;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.sun.net.httpserver.HttpServer;
import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.convert.TypeRef;
import io.github.reqhelme.client.error.HttpClientErrorException;
import io.github.reqhelme.core.exception.ConversionException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JacksonJsonConverterTest {

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Customer(String firstName, int age) {
    }

    record Problem(String code) {
    }

    private HttpServer server;
    private final AtomicReference<String> lastBody = new AtomicReference<>();
    private final AtomicReference<String> lastContentType = new AtomicReference<>();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/customer", exchange -> reply(exchange.getResponseBody(), exchange, 200,
                "{\"firstName\":\"Ada\",\"age\":36}"));
        server.createContext("/customers", exchange -> reply(exchange.getResponseBody(), exchange, 200,
                "[{\"firstName\":\"Ada\",\"age\":36},{\"firstName\":\"Alan\",\"age\":41}]"));
        server.createContext("/snake", exchange -> reply(exchange.getResponseBody(), exchange, 200,
                "{\"first_name\":\"Grace\",\"age\":85}"));
        server.createContext("/malformed", exchange -> reply(exchange.getResponseBody(), exchange, 200, "{not json"));
        server.createContext("/problem", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/problem+json");
            byte[] bytes = "{\"code\":\"CUSTOMER_LOCKED\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(409, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.createContext("/echo", exchange -> {
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            lastContentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            reply(exchange.getResponseBody(), exchange, 200, "{\"firstName\":\"ok\",\"age\":1}");
        });
        server.start();
    }

    private static void reply(OutputStream out, com.sun.net.httpserver.HttpExchange exchange, int status, String json)
            throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (out) {
            out.write(bytes);
        }
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Test
    void jsonWorksWithoutConfigurationThroughServiceLoader() {
        try (ReqHelmeClient client = ReqHelmeClient.create(baseUrl())) {
            assertThat(client.get().uri("/customer").retrieve().body(Customer.class))
                    .isEqualTo(new Customer("Ada", 36));
            List<Customer> all = client.get().uri("/customers").retrieve().body(new TypeRef<List<Customer>>() { });
            assertThat(all).extracting(Customer::firstName).containsExactly("Ada", "Alan");
        }
    }

    @Test
    void requestBodyIsJsonAndStringsStayRaw() {
        try (ReqHelmeClient client = ReqHelmeClient.create(baseUrl())) {
            client.post().uri("/echo").body(new Customer("Bob", 20)).retrieve().toBodilessEntity();
            assertThat(lastBody.get()).isEqualTo("{\"firstName\":\"Bob\",\"age\":20}");
            assertThat(lastContentType.get()).isEqualTo("application/json");

            client.post().uri("/echo").body("{\"raw\":true}").retrieve().toBodilessEntity();
            assertThat(lastBody.get()).isEqualTo("{\"raw\":true}");
        }
    }

    @Test
    void clientMapperReplacesTheDefaultOnly() {
        JsonMapper snake = JsonMapper.builder().propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build();
        try (ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(baseUrl())
                .apply(ReqHelmeJackson.jsonMapper(snake)).build()) {
            assertThat(client.get().uri("/snake").retrieve().body(Customer.class)).isEqualTo(new Customer("Grace", 85));
            assertThat(client.post().uri("/echo").body("text").retrieve().body(Customer.class).age()).isEqualTo(1);
            assertThat(lastBody.get()).isEqualTo("text");
        }
    }

    @Test
    void perRequestDirectionalMappers() {
        JsonMapper snake = JsonMapper.builder().propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build();
        try (ReqHelmeClient client = ReqHelmeClient.create(baseUrl())) {
            client.post().uri("/echo")
                    .requestConverter(JacksonJsonConverter.of(snake))
                    .body(new Customer("Eve", 30))
                    .retrieve().toBodilessEntity();
            assertThat(lastBody.get()).isEqualTo("{\"first_name\":\"Eve\",\"age\":30}");

            Customer fromSnake = client.get().uri("/snake")
                    .responseConverter(JacksonJsonConverter.of(snake))
                    .retrieve().body(Customer.class);
            assertThat(fromSnake.firstName()).isEqualTo("Grace");

            assertThat(client.get().uri("/snake").retrieve().body(Customer.class).firstName()).isNull();
        }
    }

    @Test
    void errorBodyConvertsWithTheClientConverters() {
        try (ReqHelmeClient client = ReqHelmeClient.create(baseUrl())) {
            assertThatThrownBy(() -> client.get().uri("/problem").retrieve().body(Customer.class))
                    .isInstanceOfSatisfying(HttpClientErrorException.class,
                            e -> assertThat(e.getResponseBodyAs(Problem.class).code()).isEqualTo("CUSTOMER_LOCKED"));
        }
    }

    @Test
    void malformedJsonIsAConversionException() {
        try (ReqHelmeClient client = ReqHelmeClient.create(baseUrl())) {
            assertThatThrownBy(() -> client.get().uri("/malformed").retrieve().body(Customer.class))
                    .isInstanceOf(ConversionException.class);
        }
    }
}

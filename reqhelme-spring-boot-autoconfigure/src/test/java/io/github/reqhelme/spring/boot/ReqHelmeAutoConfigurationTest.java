package io.github.reqhelme.spring.boot;

import com.sun.net.httpserver.HttpServer;
import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.error.HttpClientErrorException;
import io.github.reqhelme.client.error.ReqHelmeAdvice;
import io.github.reqhelme.client.error.ReqHelmeExceptionHandler;
import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.client.interceptor.HeaderProvider;
import io.github.reqhelme.test.MockHttp;
import io.github.reqhelme.test.MockResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cache.CacheManager;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReqHelmeAutoConfigurationTest {

    private HttpServer server;
    private static final String TOKEN_PATH = "/oauth/token";

    private final List<Map<String, List<String>>> received = new CopyOnWriteArrayList<>();
    private final AtomicInteger tokenCalls = new AtomicInteger();

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class, ReqHelmeAutoConfiguration.class));

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            received.add(Map.copyOf(exchange.getRequestHeaders()));
            int status = exchange.getRequestURI().getPath().equals("/missing") ? 404 : 200;
            String json = "{\"first_name\":\"Ada\"}";
            if (exchange.getRequestURI().getPath().equals(TOKEN_PATH)) {
                json = "{\"access_token\":\"t" + tokenCalls.incrementAndGet() + "\",\"expires_in\":600}";
            }
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private String lastHeader(String name) {
        for (Map.Entry<String, List<String>> e : received.getLast().entrySet()) {
            if (e.getKey().equalsIgnoreCase(name)) {
                return e.getValue().getFirst();
            }
        }
        return null;
    }

    @Test
    void worksWithoutAnyConfiguration() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(ReqHelmeClient.Builder.class).hasSingleBean(ReqHelmeClients.class);
            ReqHelmeClient client = context.getBean(ReqHelmeClient.class);
            assertThat(client.get().uri(url() + "/x").retrieve().body(String.class)).contains("Ada");
        });
    }

    @Test
    void defaultsAreInheritedAndClientsOverridePartially() {
        runner.withPropertyValues(
                        "reqhelme.defaults.headers.X-Env=test",
                        "reqhelme.defaults.headers.X-Team=core",
                        "reqhelme.clients.payments.base-url=" + url(),
                        "reqhelme.clients.payments.headers.X-Team=payments")
                .run(context -> {
                    ReqHelmeClient payments = context.getBean(ReqHelmeClients.class).get("payments");
                    payments.get().uri("/x").retrieve().body(String.class);
                    assertThat(lastHeader("X-Env")).isEqualTo("test");
                    assertThat(lastHeader("X-Team")).isEqualTo("payments");
                });
    }

    @Test
    void injectedBuilderIsImmutableAndShared() {
        runner.withPropertyValues("reqhelme.defaults.headers.X-Env=test").run(context -> {
            ReqHelmeClient.Builder builder = context.getBean(ReqHelmeClient.Builder.class);
            try (ReqHelmeClient a = builder.baseUrl(url()).defaultHeader("X-Client", "a").build();
                 ReqHelmeClient b = builder.baseUrl(url()).build()) {
                a.get().uri("/x").retrieve().body(String.class);
                assertThat(lastHeader("X-Client")).isEqualTo("a");
                b.get().uri("/x").retrieve().body(String.class);
                assertThat(lastHeader("X-Client")).isNull();
                assertThat(lastHeader("X-Env")).isEqualTo("test");
            }
        });
    }

    @Test
    void namedClientsAreQualifierBeansAndNeverReplaceUserBeans() {
        runner.withPropertyValues(
                        "reqhelme.clients.payment-service.base-url=" + url(),
                        "reqhelme.clients.customerClient.base-url=" + url())
                .withUserConfiguration(UserClientConfiguration.class, QualifiedConsumer.class)
                .run(context -> {
                    assertThat(context.getBean(QualifiedConsumer.class).client)
                            .isSameAs(context.getBean(ReqHelmeClients.class).get("payment-service"));
                    assertThat(context.getBean("customerClient")).isSameAs(UserClientConfiguration.USER_CLIENT);
                });
    }

    @Test
    void customizersRunInOrderAndScopedOnesOnlyForTheirClient() {
        runner.withPropertyValues("reqhelme.clients.payments.base-url=" + url(),
                        "reqhelme.clients.orders.base-url=" + url())
                .withUserConfiguration(CustomizerConfiguration.class)
                .run(context -> {
                    ReqHelmeClients clients = context.getBean(ReqHelmeClients.class);
                    clients.get("payments").get().uri("/x").retrieve().body(String.class);
                    assertThat(lastHeader("X-Order")).isEqualTo("second");
                    assertThat(lastHeader("X-Scope")).isEqualTo("payments-only");

                    clients.get("orders").get().uri("/x").retrieve().body(String.class);
                    assertThat(lastHeader("X-Scope")).isNull();
                });
    }

    @Test
    void credentialHeadersAreRejectedInGlobalDefaults() {
        runner.withPropertyValues("reqhelme.defaults.headers.Authorization=Bearer x")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void missingBeanReferenceFailsAtStartup() {
        runner.withPropertyValues("reqhelme.defaults.executor=noSuchExecutor")
                .run(context -> assertThat(context).getFailure()
                        .hasStackTraceContaining("reqhelme.defaults.executor references bean 'noSuchExecutor'"));
    }

    @Test
    void applicationJsonMapperIsReused() {
        runner.withPropertyValues("spring.jackson.property-naming-strategy=SNAKE_CASE")
                .run(context -> {
                    ReqHelmeClient client = context.getBean(ReqHelmeClient.Builder.class).baseUrl(url()).build();
                    Person person = client.get().uri("/x").retrieve().body(Person.class);
                    assertThat(person.firstName()).isEqualTo("Ada");
                });
    }

    @Test
    void adviceBeansAreDiscovered() {
        runner.withUserConfiguration(AdviceConfiguration.class).run(context -> {
            ReqHelmeClient client = context.getBean(ReqHelmeClient.Builder.class).baseUrl(url()).build();
            assertThatThrownBy(() -> client.get().uri("/missing").retrieve().body(String.class))
                    .isInstanceOf(IllegalStateException.class).hasMessage("mapped by advice");
        });
    }

    @Test
    void explicitlyDisabledRedirectsOverrideDefaults() {
        runner.withPropertyValues("reqhelme.defaults.redirects.follow=true",
                        "reqhelme.clients.strict.redirects.follow=false",
                        "reqhelme.clients.strict.base-url=" + url())
                .run(context -> assertThat(context.getBean(ReqHelmeClients.class).get("strict")).isNotNull());
    }

    record Person(String firstName) {
    }

    @Configuration(proxyBeanMethods = false)
    static class UserClientConfiguration {
        static final ReqHelmeClient USER_CLIENT = ReqHelmeClient.builder().timeout(Duration.ofSeconds(1)).build();

        @Bean
        ReqHelmeClient customerClient() {
            return USER_CLIENT;
        }
    }

    static class QualifiedConsumer {
        final ReqHelmeClient client;

        QualifiedConsumer(@Qualifier("payment-service") ReqHelmeClient client) {
            this.client = client;
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class CustomizerConfiguration {
        @Bean
        @Order(2)
        ReqHelmeClientCustomizer second() {
            return builder -> builder.defaultHeader("X-Order", "second");
        }

        @Bean
        @Order(1)
        ReqHelmeClientCustomizer first() {
            return builder -> builder.defaultHeader("X-Order", "first");
        }

        @Bean
        ReqHelmeClientCustomizer paymentsOnly() {
            return ReqHelmeClientCustomizer.forClient("payments", builder -> builder.defaultHeader("X-Scope", "payments-only"));
        }
    }

    @ReqHelmeAdvice
    public static class GlobalAdvice {
        @ReqHelmeExceptionHandler
        public RuntimeException onClientError(HttpClientErrorException e) {
            return new IllegalStateException("mapped by advice", e);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class AdviceConfiguration {
        @Bean
        GlobalAdvice globalAdvice() {
            return new GlobalAdvice();
        }
    }

    @Test
    void clientsExtendOtherClientsAndReferenceBeans() {
        runner.withPropertyValues(
                        "reqhelme.clients.internal.base-url=" + url(),
                        "reqhelme.clients.internal.headers.X-Type=internal",
                        "reqhelme.clients.internal.header-providers=correlationHeaders",
                        "reqhelme.clients.orders.extends=internal",
                        "reqhelme.clients.orders.headers.X-Team=orders")
                .withUserConfiguration(HeaderProviderConfiguration.class)
                .run(context -> {
                    ReqHelmeClient orders = context.getBean(ReqHelmeClients.class).get("orders");
                    orders.get().uri("/x").retrieve().body(String.class);
                    assertThat(lastHeader("X-Type")).isEqualTo("internal");
                    assertThat(lastHeader("X-Team")).isEqualTo("orders");
                    assertThat(lastHeader("X-Correlation-Id")).isEqualTo("corr-1");
                });
    }

    @Test
    void extendsCycleFailsStartup() {
        runner.withPropertyValues(
                        "reqhelme.clients.a.extends=b",
                        "reqhelme.clients.b.extends=a")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context).getFailure().hasStackTraceContaining("cycle");
                });
    }

    @Test
    void higherPrecedenceAdviceReplacesLibraryAdvice() {
        runner.withPropertyValues("reqhelme.clients.payments.base-url=" + url())
                .withUserConfiguration(LayeredAdviceConfiguration.class)
                .run(context -> {
                    ReqHelmeClient payments = context.getBean(ReqHelmeClients.class).get("payments");
                    assertThatThrownBy(() -> payments.get().uri("/missing").retrieve().body(String.class))
                            .isInstanceOf(IllegalArgumentException.class)
                            .hasMessage("application");
                });
    }

    @Configuration(proxyBeanMethods = false)
    static class HeaderProviderConfiguration {
        @Bean
        HeaderProvider correlationHeaders() {
            return (destination, headers) -> headers.accept("X-Correlation-Id", "corr-1");
        }
    }

    @Order(Ordered.LOWEST_PRECEDENCE)
    @ReqHelmeAdvice
    public static class LibraryAdvice {
        @ReqHelmeExceptionHandler
        public RuntimeException onClientError(HttpClientErrorException e) {
            return new IllegalStateException("library", e);
        }
    }

    @Order(0)
    @ReqHelmeAdvice
    public static class ApplicationAdvice {
        @ReqHelmeExceptionHandler
        public RuntimeException onClientError(HttpClientErrorException e) {
            return new IllegalArgumentException("application", e);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class LayeredAdviceConfiguration {
        @Bean
        LibraryAdvice libraryAdvice() {
            return new LibraryAdvice();
        }

        @Bean
        ApplicationAdvice applicationAdvice() {
            return new ApplicationAdvice();
        }
    }

    @Test
    void transportBeanReplacesTheNetworkForTests() {
        runner.withPropertyValues(
                        "reqhelme.defaults.transport=mockHttp",
                        "reqhelme.defaults.connect-timeout=2s",
                        "reqhelme.clients.orders.base-url=http://orders.test")
                .withUserConfiguration(MockTransportConfiguration.class)
                .run(context -> {
                    MockHttp mock = context.getBean(MockHttp.class);
                    mock.on(HttpMethod.GET, "/orders/{id}").respond(MockResponse.text(200, "order 7"));
                    ReqHelmeClient orders = context.getBean(ReqHelmeClients.class).get("orders");
                    assertThat(orders.get().uri("/orders/{id}", 7).retrieve().body(String.class)).isEqualTo("order 7");
                    mock.verify(HttpMethod.GET, "/orders/{id}").times(1);
                });
    }

    @Configuration(proxyBeanMethods = false)
    static class MockTransportConfiguration {
        @Bean
        MockHttp mockHttp() {
            return MockHttp.create();
        }
    }

    @Test
    void clientsShareTokensThroughASpringCache() {
        runner.withPropertyValues(
                        "reqhelme.clients.orders.base-url=" + url(),
                        "reqhelme.clients.orders.auth.oauth2.token-uri=" + url() + TOKEN_PATH,
                        "reqhelme.clients.orders.auth.oauth2.client-id=app",
                        "reqhelme.clients.orders.auth.oauth2.client-secret=secret",
                        "reqhelme.clients.orders.auth.oauth2.shared-cache=tokens",
                        "reqhelme.clients.billing.extends=orders")
                .withUserConfiguration(TokenCacheConfiguration.class)
                .run(context -> {
                    ReqHelmeClients clients = context.getBean(ReqHelmeClients.class);
                    clients.get("orders").get().uri("/x").retrieve().body(String.class);
                    assertThat(lastHeader("Authorization")).isEqualTo("Bearer t1");
                    clients.get("billing").get().uri("/x").retrieve().body(String.class);
                    assertThat(lastHeader("Authorization")).isEqualTo("Bearer t1");
                    assertThat(tokenCalls).hasValue(1);
                });
    }

    @Configuration(proxyBeanMethods = false)
    static class TokenCacheConfiguration {
        @Bean
        CacheManager cacheManager() {
            return new ConcurrentMapCacheManager("tokens");
        }
    }

    @Test
    void propertyConfiguredOAuth2UsesTheMockTransportToo() {
        runner.withPropertyValues(
                        "reqhelme.defaults.transport=mockHttp",
                        "reqhelme.clients.orders.base-url=http://orders.test",
                        "reqhelme.clients.orders.auth.oauth2.token-uri=http://idp.test/oauth/token",
                        "reqhelme.clients.orders.auth.oauth2.client-id=app",
                        "reqhelme.clients.orders.auth.oauth2.client-secret=secret")
                .withUserConfiguration(MockTransportConfiguration.class)
                .run(context -> {
                    MockHttp mock = context.getBean(MockHttp.class);
                    mock.on(HttpMethod.POST, "/oauth/token")
                            .respond(MockResponse.oauth2Token("mock-token", Duration.ofMinutes(5)));
                    mock.on(HttpMethod.GET, "/orders").respond(MockResponse.text(200, "[]"));
                    ReqHelmeClient orders = context.getBean(ReqHelmeClients.class).get("orders");
                    assertThat(orders.get().uri("/orders").retrieve().body(String.class)).isEqualTo("[]");
                    mock.inOrder().verify(HttpMethod.POST, "/oauth/token").verify(HttpMethod.GET, "/orders");
                    mock.verify(HttpMethod.GET, "/orders").withHeader("Authorization", "Bearer mock-token").times(1);
                });
    }

    @Test
    void rejectedTokenSettingsAreValidatedAtStartup() {
        runner.withPropertyValues(
                        "reqhelme.clients.orders.base-url=" + url(),
                        "reqhelme.clients.orders.auth.oauth2.token-uri=" + url() + "/oauth/token",
                        "reqhelme.clients.orders.auth.oauth2.client-id=app",
                        "reqhelme.clients.orders.auth.oauth2.client-secret=secret",
                        "reqhelme.clients.orders.auth.oauth2.on-rejected-token=refresh",
                        "reqhelme.clients.orders.auth.oauth2.rejected-token-statuses=401,500")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context).getFailure().hasStackTraceContaining("rejected-token-statuses");
                });
    }

    @Test
    void tokenRequestsUseTheClientsTransport() {
        runner.withPropertyValues(
                        "reqhelme.defaults.transport=mockHttp",
                        "reqhelme.clients.orders.base-url=http://orders.test",
                        "reqhelme.clients.orders.auth.oauth2.token-uri=http://idp.test/oauth/token",
                        "reqhelme.clients.orders.auth.oauth2.client-id=app",
                        "reqhelme.clients.orders.auth.oauth2.client-secret=secret")
                .withUserConfiguration(MockTransportConfiguration.class)
                .run(context -> {
                    MockHttp mock = context.getBean(MockHttp.class);
                    mock.on(HttpMethod.POST, "/oauth/token")
                            .respond(MockResponse.oauth2Token("mock-token", Duration.ofMinutes(5)));
                    mock.on(HttpMethod.GET, "/orders").respond(MockResponse.text(200, "[]"));
                    ReqHelmeClient orders = context.getBean(ReqHelmeClients.class).get("orders");
                    assertThat(orders.get().uri("/orders").retrieve().body(String.class)).isEqualTo("[]");
                    mock.verify(HttpMethod.POST, "/oauth/token").times(1);
                    mock.verify(HttpMethod.GET, "/orders").withHeader("Authorization", "Bearer mock-token").times(1);
                });
    }
}

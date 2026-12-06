package io.github.reqhelme.spring.boot;

import io.github.reqhelme.client.ReqHelmeClient;

import java.net.URI;
import java.util.Locale;
import java.util.Objects;

/**
 * Customizes the builders of Spring-managed clients (equivalent of Spring Boot's
 * {@code RestClientCustomizer}). Builders are immutable, so a customizer returns the builder to use.
 * Customizers run in {@code @Order}/{@code Ordered} order.
 *
 * <pre>{@code
 * @Bean
 * ReqHelmeClientCustomizer timeouts() {
 *     return builder -> builder.timeout(Duration.ofSeconds(5));
 * }
 *
 * @Bean
 * ReqHelmeClientCustomizer payments() {
 *     return ReqHelmeClientCustomizer.forClient("payment-service", builder -> builder.maxConcurrentRequests(20));
 * }
 * }</pre>
 *
 * <p>Scoped customizers apply only to named clients from {@code reqhelme.clients} (and builders from
 * {@link ReqHelmeClients#builder(String)}). Host scoping is evaluated against the client's base URL.
 * For requests to dynamic URLs, use host-scoped exception handlers or interceptors, which see the
 * actual destination.
 */
@FunctionalInterface
public interface ReqHelmeClientCustomizer {

    ReqHelmeClient.Builder customize(ReqHelmeClient.Builder builder);

    /** Whether this customizer applies to the given client; global customizers apply to all. */
    default boolean appliesTo(ClientTarget target) {
        return true;
    }

    /** The client a builder is prepared for. Both values are {@code null} for the general builder. */
    record ClientTarget(String name, String baseUrl) {

        public static final ClientTarget GENERAL = new ClientTarget(null, null);

        public String host() {
            if (baseUrl == null) {
                return null;
            }
            try {
                String host = URI.create(baseUrl).getHost();
                return host == null ? null : host.toLowerCase(Locale.ROOT);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }

    static ReqHelmeClientCustomizer forClient(String clientName, ReqHelmeClientCustomizer customizer) {
        Objects.requireNonNull(clientName, "clientName");
        Objects.requireNonNull(customizer, "customizer");
        return new ReqHelmeClientCustomizer() {
            @Override
            public ReqHelmeClient.Builder customize(ReqHelmeClient.Builder builder) {
                return customizer.customize(builder);
            }

            @Override
            public boolean appliesTo(ClientTarget target) {
                return clientName.equals(target.name());
            }
        };
    }

    /** Exact host match (case-insensitive) against the client's base URL; never a substring match. */
    static ReqHelmeClientCustomizer forHost(String host, ReqHelmeClientCustomizer customizer) {
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(customizer, "customizer");
        String normalized = host.toLowerCase(Locale.ROOT);
        return new ReqHelmeClientCustomizer() {
            @Override
            public ReqHelmeClient.Builder customize(ReqHelmeClient.Builder builder) {
                return customizer.customize(builder);
            }

            @Override
            public boolean appliesTo(ClientTarget target) {
                return normalized.equals(target.host());
            }
        };
    }
}

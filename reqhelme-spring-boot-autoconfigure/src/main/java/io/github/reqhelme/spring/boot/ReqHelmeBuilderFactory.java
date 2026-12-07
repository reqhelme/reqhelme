package io.github.reqhelme.spring.boot;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.error.ExceptionHandlers;
import io.github.reqhelme.core.exception.ReqHelmeConfigurationException;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ssl.SslBundles;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * Produces preconfigured builders. Precedence, lowest first:
 * <ol>
 *   <li>ReqHelme built-in defaults</li>
 *   <li>application infrastructure (the application's Jackson {@code JsonMapper})</li>
 *   <li>{@code reqhelme.defaults}</li>
 *   <li>global {@link ReqHelmeClientCustomizer}s, in order</li>
 *   <li>{@code reqhelme.clients.<name>} (named clients only)</li>
 *   <li>client- and host-scoped customizers, in order (named clients only)</li>
 *   <li>whatever the application calls on the returned builder</li>
 *   <li>request templates and individual requests</li>
 * </ol>
 * Each customizer runs at most once per builder.
 */
public final class ReqHelmeBuilderFactory {

    private static final String CLIENTS_PREFIX = "reqhelme.clients.";

    private final ReqHelmeProperties properties;
    private final ClientPropertiesApplier applier;
    private final ExceptionHandlers exceptionHandlers;
    private final List<UnaryOperator<ReqHelmeClient.Builder>> infrastructure;
    private final List<ReqHelmeClientCustomizer> customizers;

    ReqHelmeBuilderFactory(ReqHelmeProperties properties, BeanFactory beanFactory,
                           ObjectProvider<SslBundles> sslBundles, ExceptionHandlers exceptionHandlers,
                           List<UnaryOperator<ReqHelmeClient.Builder>> infrastructure,
                           List<ReqHelmeClientCustomizer> customizers) {
        this.properties = properties;
        this.applier = new ClientPropertiesApplier(beanFactory, sslBundles);
        this.exceptionHandlers = exceptionHandlers;
        this.infrastructure = List.copyOf(infrastructure);
        this.customizers = List.copyOf(customizers);
    }

    /** The general builder: defaults and global customizers only. */
    public ReqHelmeClient.Builder general() {
        ReqHelmeClient.Builder builder = base();
        for (ReqHelmeClientCustomizer customizer : customizers) {
            if (customizer.appliesTo(ReqHelmeClientCustomizer.ClientTarget.GENERAL)) {
                builder = customize(customizer, builder);
            }
        }
        return builder;
    }

    /** Builder for a named client; the name need not exist in {@code reqhelme.clients}. */
    public ReqHelmeClient.Builder named(String name) {
        Objects.requireNonNull(name, "name");
        ReqHelmeClient.Builder builder = general().name(name);
        String baseUrl = properties.getDefaults().getBaseUrl();
        for (String clientName : inheritanceChain(name)) {
            ReqHelmeProperties.Client client = properties.getClients().get(clientName);
            builder = applier.apply(builder, client, properties.getDefaults(), CLIENTS_PREFIX + clientName, true);
            if (client.getBaseUrl() != null) {
                baseUrl = client.getBaseUrl();
            }
        }
        ReqHelmeClientCustomizer.ClientTarget target = new ReqHelmeClientCustomizer.ClientTarget(name, baseUrl);
        for (ReqHelmeClientCustomizer customizer : customizers) {
            boolean global = customizer.appliesTo(ReqHelmeClientCustomizer.ClientTarget.GENERAL);
            if (!global && customizer.appliesTo(target)) {
                builder = customize(customizer, builder);
            }
        }
        return builder;
    }

    /** The client and the clients it extends, most general first; empty if the name is not configured. */
    private List<String> inheritanceChain(String name) {
        List<String> chain = new ArrayList<>();
        String current = name;
        while (current != null && properties.getClients().containsKey(current)) {
            if (chain.contains(current)) {
                throw new ReqHelmeConfigurationException(CLIENTS_PREFIX + name + ".extends forms a cycle: " + chain);
            }
            chain.add(current);
            String parent = properties.getClients().get(current).getExtends();
            if (parent != null && !properties.getClients().containsKey(parent)) {
                throw new ReqHelmeConfigurationException(CLIENTS_PREFIX + current + ".extends refers to '" + parent
                        + "', which is not configured under " + CLIENTS_PREFIX.substring(0, CLIENTS_PREFIX.length() - 1));
            }
            current = parent;
        }
        Collections.reverse(chain);
        return chain;
    }

    private ReqHelmeClient.Builder base() {
        ReqHelmeClient.Builder builder = ReqHelmeClient.builder();
        if (!exceptionHandlers.isEmpty()) {
            builder = builder.exceptionHandlers(exceptionHandlers);
        }
        for (UnaryOperator<ReqHelmeClient.Builder> step : infrastructure) {
            builder = step.apply(builder);
        }
        return applier.apply(builder, properties.getDefaults(), null, "reqhelme.defaults", false);
    }

    private static ReqHelmeClient.Builder customize(ReqHelmeClientCustomizer customizer, ReqHelmeClient.Builder builder) {
        ReqHelmeClient.Builder result = customizer.customize(builder);
        if (result == null) {
            throw new ReqHelmeConfigurationException(customizer.getClass().getName() + " returned null");
        }
        return result;
    }
}

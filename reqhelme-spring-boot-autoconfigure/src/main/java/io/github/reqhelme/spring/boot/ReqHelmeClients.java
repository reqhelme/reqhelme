package io.github.reqhelme.spring.boot;

import io.github.reqhelme.client.ReqHelmeClient;
import org.springframework.beans.factory.DisposableBean;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Clients declared under {@code reqhelme.clients}. Each name maps to one client, created on first
 * use and reused afterwards. The same instances are available as beans qualified by the client
 * name. Closed when the application context closes.
 */
public final class ReqHelmeClients implements DisposableBean {

    private final Set<String> names;
    private final ReqHelmeBuilderFactory builders;
    private final Map<String, ReqHelmeClient> clients = new ConcurrentHashMap<>();

    ReqHelmeClients(Set<String> names, ReqHelmeBuilderFactory builders) {
        this.names = Set.copyOf(names);
        this.builders = builders;
    }

    /** The named client. */
    public ReqHelmeClient get(String name) {
        if (!names.contains(name)) {
            throw new IllegalArgumentException("No client '" + name + "' under reqhelme.clients; known: " + names);
        }
        return clients.computeIfAbsent(name, n -> builders.named(n).build());
    }

    /**
     * A builder with the named client's configuration, for deriving an independent client. The
     * caller owns clients built from it.
     */
    public ReqHelmeClient.Builder builder(String name) {
        return builders.named(name);
    }

    public Set<String> names() {
        return names;
    }

    @Override
    public void destroy() {
        clients.values().forEach(ReqHelmeClient::close);
        clients.clear();
    }
}

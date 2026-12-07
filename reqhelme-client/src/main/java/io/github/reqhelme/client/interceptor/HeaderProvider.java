package io.github.reqhelme.client.interceptor;

import io.github.reqhelme.client.http.HostPattern;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.core.exception.ReqHelmeConfigurationException;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.BiConsumer;

/**
 * Supplies headers for each outgoing request from wherever the application keeps request
 * information (MDC, a ThreadLocal, a ScopedValue, servlet request attributes, a context object).
 * ReqHelme does not know or care where the values come from.
 *
 * <pre>{@code
 * HeaderProvider correlation = (destination, headers) -> headers.accept("X-Correlation-Id", MDC.get("correlationId"));
 * builder.headerProvider(correlation, "*.internal.example.com");
 * }</pre>
 *
 * <p>Runs once per request, before interceptors, on the thread that executes the request; for async
 * requests that is the worker thread after the client's context propagators have restored the
 * caller's context. A {@code null} value is skipped. Credential headers ({@code Authorization},
 * {@code Proxy-Authorization}, {@code Cookie}) are rejected; use the client's authentication instead.
 * Providers must be thread-safe; one instance can serve any number of clients.
 */
@FunctionalInterface
public interface HeaderProvider {

    /**
     * @param destination the request URI
     * @param headers     accepts a header name and value; setting a name replaces earlier values
     */
    void provide(URI destination, BiConsumer<String, String> headers);

    /**
     * An initializer that applies {@code provider} to requests whose host matches one of
     * {@code hostPatterns} ({@code api.example.com}, {@code *.example.com} or an origin), or to every
     * request when no pattern is given.
     */
    static ClientRequestInitializer initializer(HeaderProvider provider, String... hostPatterns) {
        Objects.requireNonNull(provider, "provider");
        List<HostPattern> patterns = Arrays.stream(hostPatterns).map(HostPattern::parse).toList();
        return request -> {
            URI destination = request.uri();
            if (!patterns.isEmpty() && patterns.stream().noneMatch(pattern -> pattern.matches(destination))) {
                return;
            }
            provider.provide(destination, (name, value) -> {
                Objects.requireNonNull(name, "name");
                if (HttpHeaders.CREDENTIAL_HEADER_KEYS.contains(name.toLowerCase(Locale.ROOT))) {
                    throw new ReqHelmeConfigurationException("Header provider tried to set credential header '"
                            + name + "'; configure authentication on the client instead");
                }
                if (value != null) {
                    request.headers().set(name, value);
                }
            });
        };
    }
}

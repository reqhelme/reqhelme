package io.github.reqhelme.client.internal;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.RequestTemplate;
import io.github.reqhelme.client.auth.AuthProvider;
import io.github.reqhelme.client.convert.BodyConverter;
import io.github.reqhelme.client.error.ExceptionMapper;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.client.http.MediaType;
import io.github.reqhelme.client.observe.LoggingOptions;
import io.github.reqhelme.client.resilience.RetryPolicy;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * Stores customizations as a persistent (shared-tail) list and replays them onto each new spec.
 * Deriving a template allocates one node; nothing is copied.
 */
final class DefaultRequestTemplate implements RequestTemplate {

    private record Step(Consumer<ReqHelmeClient.RequestBodySpec> action, Step previous) {
    }

    private final DefaultReqHelmeClient client;
    private final Step last;

    DefaultRequestTemplate(DefaultReqHelmeClient client, Step last) {
        this.client = client;
        this.last = last;
    }

    static DefaultRequestTemplate empty(DefaultReqHelmeClient client) {
        return new DefaultRequestTemplate(client, null);
    }

    private DefaultRequestTemplate then(Consumer<ReqHelmeClient.RequestBodySpec> action) {
        return new DefaultRequestTemplate(client, new Step(action, last));
    }

    @Override
    public RequestTemplate header(String name, String... values) {
        if (!HttpHeaders.isToken(name)) {
            throw new IllegalArgumentException("Invalid header name: " + name);
        }
        String[] copy = values.clone();
        return then(spec -> spec.header(name, copy));
    }

    @Override
    public RequestTemplate removeHeader(String name) {
        return then(spec -> spec.removeHeader(name));
    }

    @Override
    public RequestTemplate accept(MediaType... mediaTypes) {
        MediaType[] copy = mediaTypes.clone();
        return then(spec -> spec.accept(copy));
    }

    @Override
    public RequestTemplate cookie(String name, String value) {
        DefaultClientBuilder.requireCookieName(name);
        return then(spec -> spec.cookie(name, value));
    }

    @Override
    public RequestTemplate attribute(String name, Object value) {
        return then(spec -> spec.attribute(name, value));
    }

    @Override
    public RequestTemplate apiVersion(Object version) {
        return then(spec -> spec.apiVersion(version));
    }

    @Override
    public RequestTemplate timeout(Duration timeout) {
        Objects.requireNonNull(timeout, "timeout");
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        return then(spec -> spec.timeout(timeout));
    }

    @Override
    public RequestTemplate executor(Executor executor) {
        return then(spec -> spec.executor(executor));
    }

    @Override
    public RequestTemplate resourceGroup(String name) {
        Objects.requireNonNull(name, "name");
        return then(spec -> spec.resourceGroup(name));
    }

    @Override
    public RequestTemplate logging(LoggingOptions options) {
        Objects.requireNonNull(options, "options");
        return then(spec -> spec.logging(options));
    }

    @Override
    public RequestTemplate retry(RetryPolicy policy) {
        Objects.requireNonNull(policy, "policy");
        return then(spec -> spec.retry(policy));
    }

    @Override
    public RequestTemplate auth(AuthProvider provider) {
        Objects.requireNonNull(provider, "provider");
        return then(spec -> spec.auth(provider));
    }

    @Override
    public RequestTemplate cachePartition(String partition) {
        Objects.requireNonNull(partition, "partition");
        return then(spec -> spec.cachePartition(partition));
    }

    @Override
    public RequestTemplate recoveryBudget(Duration budget) {
        Objects.requireNonNull(budget, "budget");
        return then(spec -> spec.recoveryBudget(budget));
    }

    @Override
    public RequestTemplate converter(BodyConverter converter) {
        Objects.requireNonNull(converter, "converter");
        return then(spec -> spec.converter(converter));
    }

    @Override
    public RequestTemplate requestConverter(BodyConverter converter) {
        Objects.requireNonNull(converter, "converter");
        return then(spec -> spec.requestConverter(converter));
    }

    @Override
    public RequestTemplate responseConverter(BodyConverter converter) {
        Objects.requireNonNull(converter, "converter");
        return then(spec -> spec.responseConverter(converter));
    }

    @Override
    public <E extends Throwable> RequestTemplate exceptionHandler(Class<E> type, ExceptionMapper<? super E> mapper) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(mapper, "mapper");
        return then(spec -> spec.exceptionHandler(type, mapper));
    }

    @Override
    public RequestTemplate customize(Consumer<ReqHelmeClient.RequestBodySpec> customizer) {
        return then(Objects.requireNonNull(customizer, "customizer"));
    }

    @Override
    public ReqHelmeClient.RequestHeadersUriSpec<?> get() {
        return method(HttpMethod.GET);
    }

    @Override
    public ReqHelmeClient.RequestHeadersUriSpec<?> head() {
        return method(HttpMethod.HEAD);
    }

    @Override
    public ReqHelmeClient.RequestHeadersUriSpec<?> delete() {
        return method(HttpMethod.DELETE);
    }

    @Override
    public ReqHelmeClient.RequestHeadersUriSpec<?> options() {
        return method(HttpMethod.OPTIONS);
    }

    @Override
    public ReqHelmeClient.RequestBodyUriSpec post() {
        return method(HttpMethod.POST);
    }

    @Override
    public ReqHelmeClient.RequestBodyUriSpec put() {
        return method(HttpMethod.PUT);
    }

    @Override
    public ReqHelmeClient.RequestBodyUriSpec patch() {
        return method(HttpMethod.PATCH);
    }

    @Override
    public ReqHelmeClient.RequestBodyUriSpec method(HttpMethod method) {
        ReqHelmeClient.RequestBodyUriSpec spec = client.method(method);
        if (last == null) {
            return spec;
        }
        int size = 0;
        for (Step step = last; step != null; step = step.previous()) {
            size++;
        }
        Step[] ordered = new Step[size];
        for (Step step = last; step != null; step = step.previous()) {
            ordered[--size] = step;
        }
        for (Step step : ordered) {
            step.action().accept(spec);
        }
        return spec;
    }

    @Override
    public String toString() {
        int size = 0;
        for (Step step = last; step != null; step = step.previous()) {
            size++;
        }
        return "RequestTemplate[" + size + " settings]";
    }
}

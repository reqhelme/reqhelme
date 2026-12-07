package io.github.reqhelme.client.internal;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.RequestTemplate;
import io.github.reqhelme.client.http.HttpMethod;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

final class DefaultReqHelmeClient implements ReqHelmeClient {

    private final ClientConfig config;
    private final AtomicBoolean closed = new AtomicBoolean();

    DefaultReqHelmeClient(ClientConfig config) {
        this.config = config;
    }

    @Override
    public RequestHeadersUriSpec<?> get() {
        return method(HttpMethod.GET);
    }

    @Override
    public RequestHeadersUriSpec<?> head() {
        return method(HttpMethod.HEAD);
    }

    @Override
    public RequestHeadersUriSpec<?> delete() {
        return method(HttpMethod.DELETE);
    }

    @Override
    public RequestHeadersUriSpec<?> options() {
        return method(HttpMethod.OPTIONS);
    }

    @Override
    public RequestBodyUriSpec post() {
        return method(HttpMethod.POST);
    }

    @Override
    public RequestBodyUriSpec put() {
        return method(HttpMethod.PUT);
    }

    @Override
    public RequestBodyUriSpec patch() {
        return method(HttpMethod.PATCH);
    }

    @Override
    public RequestBodyUriSpec method(HttpMethod method) {
        if (closed.get()) {
            throw new IllegalStateException("Client is closed");
        }
        return new DefaultRequestSpec(config, Objects.requireNonNull(method, "method"));
    }

    @Override
    public RequestTemplate template() {
        return DefaultRequestTemplate.empty(this);
    }

    @Override
    public Builder mutate() {
        return config.source().derive();
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        for (ResolvedGroup group : config.resourceGroups().values()) {
            group.release().run();
        }
        config.releaseTransport().run();
        if (config.runtime() != null) {
            config.runtime().close();
        }
    }
}

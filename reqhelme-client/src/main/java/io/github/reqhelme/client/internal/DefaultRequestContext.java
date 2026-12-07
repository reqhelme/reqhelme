package io.github.reqhelme.client.internal;

import io.github.reqhelme.client.error.RequestContext;
import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.core.ExecutionContext;
import io.github.reqhelme.core.ExecutionPhase;

import java.net.IDN;
import java.net.URI;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

final class DefaultRequestContext implements RequestContext {

    private final ExecutionContext context;
    private final String clientName;
    private final HttpMethod method;
    private final URI uri;
    private final String uriTemplate;
    private final Map<String, Object> attributes;

    DefaultRequestContext(ExecutionContext context, String clientName, HttpMethod method, URI uri, String uriTemplate,
                          Map<String, Object> attributes) {
        this.context = context;
        this.clientName = clientName;
        this.method = method;
        this.uri = uri;
        this.uriTemplate = uriTemplate;
        this.attributes = Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
    }

    @Override
    public String requestId() {
        return context.requestId();
    }

    @Override
    public String clientName() {
        return clientName;
    }

    @Override
    public HttpMethod method() {
        return method;
    }

    @Override
    public URI uri() {
        return uri;
    }

    @Override
    public String uriTemplate() {
        return uriTemplate;
    }

    @Override
    public String host() {
        if (uri == null || uri.getHost() == null) {
            return null;
        }
        return IDN.toASCII(uri.getHost(), IDN.ALLOW_UNASSIGNED).toLowerCase(Locale.ROOT);
    }

    @Override
    public ExecutionPhase phase() {
        return context.phase();
    }

    @Override
    public Duration elapsed() {
        return context.elapsed();
    }

    @Override
    public Duration remaining() {
        return context.deadline().remaining();
    }

    @Override
    public int responseStatus() {
        return context.responseStatus();
    }

    @Override
    public Map<String, Object> attributes() {
        return attributes;
    }

    @Override
    public int attempts() {
        return context.attempts();
    }

    @Override
    public String toString() {
        return "RequestContext[" + requestId() + ", " + method + " " + host() + "]";
    }
}

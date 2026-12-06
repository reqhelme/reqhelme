package io.reqhelme.client.internal;

import io.reqhelme.client.ApiVersionInserter;
import io.reqhelme.client.RedirectPolicy;
import io.reqhelme.client.ReqHelmeClient;
import io.reqhelme.client.ResourceGroupResolver;
import io.reqhelme.client.context.ContextPropagator;
import io.reqhelme.client.observe.RequestObserver;
import io.reqhelme.client.convert.ConverterRegistry;
import io.reqhelme.client.error.ExceptionHandlers;
import io.reqhelme.client.http.HttpHeaders;
import io.reqhelme.client.http.HttpMethod;
import io.reqhelme.client.interceptor.ClientInterceptor;
import io.reqhelme.client.interceptor.ClientRequestInitializer;
import io.reqhelme.client.transport.HttpTransport;
import io.reqhelme.client.uri.UriBuilderFactory;
import io.reqhelme.core.ConcurrencyLimiter;
import io.reqhelme.core.MonotonicClock;
import io.reqhelme.core.event.LifecycleListener;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.BiPredicate;
import java.util.function.Consumer;

/** Immutable effective configuration of one client. */
record ClientConfig(
        String clientName,
        UriBuilderFactory uriFactory,
        HttpHeaders defaultHeaders,
        Map<String, List<String>> defaultCookies,
        Object defaultApiVersion,
        ApiVersionInserter apiVersionInserter,
        Consumer<ReqHelmeClient.RequestHeadersSpec<?>> defaultRequest,
        List<StatusHandler> defaultStatusHandlers,
        ExceptionHandlers exceptionHandlers,
        List<ClientInterceptor> interceptors,
        List<ClientRequestInitializer> initializers,
        ConverterRegistry writeConverters,
        ConverterRegistry readConverters,
        BiPredicate<URI, HttpMethod> bufferPredicate,
        HttpTransport transport,
        Runnable releaseTransport,
        RedirectPolicy redirectPolicy,
        Duration timeout,
        Executor executor,
        ConcurrencyLimiter limiter,
        ConcurrencyLimiter globalLimiter,
        Map<String, ResolvedGroup> resourceGroups,
        ResourceGroupResolver groupResolver,
        List<ContextPropagator> contextPropagators,
        List<RequestObserver> observers,
        LifecycleListener listener,
        MonotonicClock clock,
        DefaultClientBuilder source) {
}

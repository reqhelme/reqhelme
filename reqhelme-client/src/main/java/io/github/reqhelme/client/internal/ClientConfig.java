package io.github.reqhelme.client.internal;

import io.github.reqhelme.client.ApiVersionInserter;
import io.github.reqhelme.client.RedirectPolicy;
import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.ResourceGroupResolver;
import io.github.reqhelme.client.cache.ResponseCache;
import io.github.reqhelme.client.context.ContextPropagator;
import io.github.reqhelme.client.observe.RequestObserver;
import io.github.reqhelme.client.resilience.RateLimiter;
import io.github.reqhelme.client.resilience.RetryBudget;
import io.github.reqhelme.client.resilience.HedgePolicy;
import io.github.reqhelme.client.resilience.RetryPolicy;
import io.github.reqhelme.client.convert.ConverterRegistry;
import io.github.reqhelme.client.error.ExceptionHandlers;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.client.interceptor.ClientInterceptor;
import io.github.reqhelme.client.interceptor.ClientRequestInitializer;
import io.github.reqhelme.client.transport.HttpTransport;
import io.github.reqhelme.client.uri.UriBuilderFactory;
import io.github.reqhelme.core.ConcurrencyLimiter;
import io.github.reqhelme.core.MonotonicClock;
import io.github.reqhelme.core.event.LifecycleListener;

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
        RetryPolicy retryPolicy,
        RetryBudget retryBudget,
        BreakerRegistry breakers,
        RateLimiter rateLimiter,
        AuthBinding auth,
        ResponseCache responseCache,
        Deduplicator deduplicator,
        HedgePolicy hedgePolicy,
        Hedging.Budgets hedgeBudgets,
        OriginLimits originLimits,
        LifecycleListener listener,
        MonotonicClock clock,
        RuntimePolicyState runtime,
        DefaultClientBuilder source) {
}

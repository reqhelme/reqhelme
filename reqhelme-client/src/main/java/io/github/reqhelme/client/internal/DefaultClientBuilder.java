package io.github.reqhelme.client.internal;

import io.github.reqhelme.client.ApiVersionInserter;
import io.github.reqhelme.client.RedirectPolicy;
import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.auth.AuthProvider;
import io.github.reqhelme.client.cache.InMemoryResponseCache;
import io.github.reqhelme.client.cache.ResponseCache;
import io.github.reqhelme.client.http.HostPattern;
import io.github.reqhelme.client.http.UriSchemes;
import io.github.reqhelme.client.uri.UriTemplate;
import io.github.reqhelme.client.ResourceGroup;
import io.github.reqhelme.client.ResourceGroupResolver;
import io.github.reqhelme.client.context.ContextPropagator;
import io.github.reqhelme.client.observe.LoggingObserver;
import io.github.reqhelme.client.observe.LoggingOptions;
import io.github.reqhelme.client.observe.RequestObserver;
import io.github.reqhelme.client.resilience.CircuitBreakerPolicy;
import io.github.reqhelme.client.resilience.AdaptiveConcurrencyPolicy;
import io.github.reqhelme.client.resilience.HedgePolicy;
import io.github.reqhelme.client.resilience.RateLimitPolicy;
import io.github.reqhelme.client.resilience.RateLimiter;
import io.github.reqhelme.client.resilience.RetryBudget;
import io.github.reqhelme.client.resilience.RetryPolicy;
import io.github.reqhelme.client.resilience.RuntimePolicies;
import io.github.reqhelme.client.convert.BodyConverter;
import io.github.reqhelme.client.convert.ConverterRegistry;
import io.github.reqhelme.client.error.ExceptionHandlers;
import io.github.reqhelme.client.error.ExceptionMapper;
import io.github.reqhelme.client.error.ResponseErrorHandler;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.client.http.HttpStatus;
import io.github.reqhelme.client.interceptor.ClientInterceptor;
import io.github.reqhelme.client.interceptor.ClientRequestInitializer;
import io.github.reqhelme.client.transport.HttpTransport;
import io.github.reqhelme.client.transport.ProxySettings;
import io.github.reqhelme.client.transport.TlsSettings;
import io.github.reqhelme.client.transport.TransportOptions;
import io.github.reqhelme.client.uri.DefaultUriBuilderFactory;
import io.github.reqhelme.client.uri.UriBuilderFactory;
import io.github.reqhelme.core.ConcurrencyLimiter;
import io.github.reqhelme.core.MonotonicClock;
import io.github.reqhelme.core.event.LifecycleListener;
import io.github.reqhelme.core.exception.ReqHelmeConfigurationException;

import javax.net.ssl.SSLContext;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * Immutable client builder. Every method returns a new builder; unchanged collections are shared
 * between instances, changed ones are copied. Safe to share and fork from any thread.
 */
public final class DefaultClientBuilder implements ReqHelmeClient.Builder {

    static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);
    static final int DEFAULT_MAX_CONCURRENT = 100;
    static final int DEFAULT_MAX_QUEUED = 1000;

    private static final class State {
        String name;
        String baseUrl;
        Map<String, Object> defaultUriVariables = Map.of();
        UriBuilderFactory uriBuilderFactory;
        HttpHeaders defaultHeaders = HttpHeaders.empty();
        Map<String, List<String>> defaultCookies = Map.of();
        Object defaultApiVersion;
        ApiVersionInserter apiVersionInserter;
        Consumer<ReqHelmeClient.RequestHeadersSpec<?>> defaultRequest;
        List<StatusHandler> statusHandlers = List.of();
        ExceptionHandlers sharedExceptionHandlers = ExceptionHandlers.empty();
        ExceptionHandlers clientExceptionHandlers = ExceptionHandlers.empty();
        List<ClientInterceptor> interceptors = List.of();
        List<ClientRequestInitializer> initializers = List.of();
        List<BodyConverter> converters;
        List<BodyConverter> requestConverters = List.of();
        List<BodyConverter> responseConverters = List.of();
        boolean discoverConverters = true;
        BiPredicate<URI, HttpMethod> bufferPredicate;
        HttpTransport transport;
        Duration timeout = DEFAULT_TIMEOUT;
        TransportOptions transportOptions;
        RedirectPolicy redirectPolicy = RedirectPolicy.NONE;
        int maxConcurrentRequests = DEFAULT_MAX_CONCURRENT;
        int maxQueuedRequests = DEFAULT_MAX_QUEUED;
        Executor executor;
        LifecycleListener listener = LifecycleListener.NOOP;
        MonotonicClock clock = MonotonicClock.system();
        List<ResourceGroup> resourceGroups = List.of();
        ResourceGroupResolver groupResolver;
        List<ContextPropagator> contextPropagators = List.of();
        ConcurrencyLimiter globalLimiter = GlobalLimits.DEFAULT;
        List<RequestObserver> observers = List.of();
        LoggingOptions logging;
        RetryPolicy retryPolicy = RetryPolicy.NONE;
        CircuitBreakerPolicy circuitBreaker;
        RateLimitPolicy rateLimit;
        HedgePolicy hedgePolicy;
        AdaptiveConcurrencyPolicy adaptiveConcurrency;
        int maxConcurrentPerOrigin;
        RuntimePolicies runtimePolicies;
        AuthProvider auth;
        List<String> authHosts = List.of();
        ResponseCache responseCache;

        State copy() {
            State copy = new State();
            copy.name = name;
            copy.baseUrl = baseUrl;
            copy.defaultUriVariables = defaultUriVariables;
            copy.uriBuilderFactory = uriBuilderFactory;
            copy.defaultHeaders = defaultHeaders;
            copy.defaultCookies = defaultCookies;
            copy.defaultApiVersion = defaultApiVersion;
            copy.apiVersionInserter = apiVersionInserter;
            copy.defaultRequest = defaultRequest;
            copy.statusHandlers = statusHandlers;
            copy.sharedExceptionHandlers = sharedExceptionHandlers;
            copy.clientExceptionHandlers = clientExceptionHandlers;
            copy.interceptors = interceptors;
            copy.initializers = initializers;
            copy.converters = converters;
            copy.requestConverters = requestConverters;
            copy.responseConverters = responseConverters;
            copy.discoverConverters = discoverConverters;
            copy.bufferPredicate = bufferPredicate;
            copy.transport = transport;
            copy.timeout = timeout;
            copy.transportOptions = transportOptions;
            copy.redirectPolicy = redirectPolicy;
            copy.maxConcurrentRequests = maxConcurrentRequests;
            copy.maxQueuedRequests = maxQueuedRequests;
            copy.executor = executor;
            copy.listener = listener;
            copy.clock = clock;
            copy.resourceGroups = resourceGroups;
            copy.groupResolver = groupResolver;
            copy.contextPropagators = contextPropagators;
            copy.globalLimiter = globalLimiter;
            copy.observers = observers;
            copy.logging = logging;
            copy.retryPolicy = retryPolicy;
            copy.circuitBreaker = circuitBreaker;
            copy.rateLimit = rateLimit;
            copy.hedgePolicy = hedgePolicy;
            copy.adaptiveConcurrency = adaptiveConcurrency;
            copy.maxConcurrentPerOrigin = maxConcurrentPerOrigin;
            copy.runtimePolicies = runtimePolicies;
            copy.auth = auth;
            copy.authHosts = authHosts;
            copy.responseCache = responseCache;
            return copy;
        }
    }

    private final State state;

    public DefaultClientBuilder() {
        this(new State());
    }

    private DefaultClientBuilder(State state) {
        this.state = state;
    }

    private DefaultClientBuilder with(Consumer<State> change) {
        State copy = state.copy();
        change.accept(copy);
        return new DefaultClientBuilder(copy);
    }

    @Override
    public ReqHelmeClient.Builder name(String name) {
        return with(b -> b.name = name);
    }

    @Override
    public ReqHelmeClient.Builder exceptionHandlers(ExceptionHandlers handlers) {
        Objects.requireNonNull(handlers, "handlers");
        ExceptionHandlers merged = state.sharedExceptionHandlers.merge(handlers);
        return with(b -> b.sharedExceptionHandlers = merged);
    }

    @Override
    public <E extends Throwable> ReqHelmeClient.Builder exceptionHandler(Class<E> type,
                                                                         ExceptionMapper<? super E> mapper) {
        ExceptionHandlers merged = state.clientExceptionHandlers.merge(
                ExceptionHandlers.builder().add(ExceptionHandlers.Scope.CLIENT, null, type, mapper).build());
        return with(b -> b.clientExceptionHandlers = merged);
    }

    @Override
    public <E extends Throwable> ReqHelmeClient.Builder exceptionHandler(
            Class<E> type, Function<? super E, ? extends RuntimeException> mapper) {
        Objects.requireNonNull(mapper, "mapper");
        return exceptionHandler(type, (ExceptionMapper<E>) (exception, context) -> mapper.apply(exception));
    }

    @Override
    public <E extends Throwable> ReqHelmeClient.Builder endpointExceptionHandler(HttpMethod method, String uriTemplate,
                                                                                 Class<E> type,
                                                                                 ExceptionMapper<? super E> mapper) {
        ExceptionHandlers merged = state.clientExceptionHandlers.merge(
                ExceptionHandlers.builder().endpoint(method, uriTemplate, type, mapper).build());
        return with(b -> b.clientExceptionHandlers = merged);
    }

    @Override
    public ReqHelmeClient.Builder baseUrl(String baseUrl) {
        return with(b -> b.baseUrl = baseUrl);
    }

    @Override
    public ReqHelmeClient.Builder baseUrl(URI baseUrl) {
        return baseUrl(baseUrl == null ? null : baseUrl.toString());
    }

    @Override
    public ReqHelmeClient.Builder defaultUriVariables(Map<String, ?> variables) {
        Map<String, Object> copy = Collections.unmodifiableMap(new LinkedHashMap<>(variables));
        return with(b -> b.defaultUriVariables = copy);
    }

    @Override
    public ReqHelmeClient.Builder uriBuilderFactory(UriBuilderFactory factory) {
        return with(b -> b.uriBuilderFactory = factory);
    }

    @Override
    public ReqHelmeClient.Builder defaultHeader(String header, String... values) {
        HttpHeaders headers = state.defaultHeaders.copy().set(header, List.of(values)).readOnly();
        return with(b -> b.defaultHeaders = headers);
    }

    @Override
    public ReqHelmeClient.Builder defaultHeaders(Consumer<HttpHeaders> headersConsumer) {
        HttpHeaders headers = state.defaultHeaders.copy();
        headersConsumer.accept(headers);
        HttpHeaders frozen = headers.readOnly();
        return with(b -> b.defaultHeaders = frozen);
    }

    @Override
    public ReqHelmeClient.Builder defaultCookie(String cookie, String... values) {
        requireCookieName(cookie);
        Map<String, List<String>> cookies = deepCopy(state.defaultCookies);
        cookies.put(cookie, new ArrayList<>(List.of(values)));
        Map<String, List<String>> frozen = freeze(cookies);
        return with(b -> b.defaultCookies = frozen);
    }

    @Override
    public ReqHelmeClient.Builder defaultCookies(Consumer<Map<String, List<String>>> cookiesConsumer) {
        Map<String, List<String>> cookies = deepCopy(state.defaultCookies);
        cookiesConsumer.accept(cookies);
        Map<String, List<String>> frozen = freeze(cookies);
        return with(b -> b.defaultCookies = frozen);
    }

    @Override
    public ReqHelmeClient.Builder defaultApiVersion(Object version) {
        return with(b -> b.defaultApiVersion = version);
    }

    @Override
    public ReqHelmeClient.Builder apiVersionInserter(ApiVersionInserter inserter) {
        return with(b -> b.apiVersionInserter = inserter);
    }

    @Override
    public ReqHelmeClient.Builder defaultRequest(Consumer<ReqHelmeClient.RequestHeadersSpec<?>> consumer) {
        Objects.requireNonNull(consumer, "defaultRequest");
        Consumer<ReqHelmeClient.RequestHeadersSpec<?>> combined =
                state.defaultRequest == null ? consumer : state.defaultRequest.andThen(consumer);
        return with(b -> b.defaultRequest = combined);
    }

    @Override
    public ReqHelmeClient.Builder defaultStatusHandler(Predicate<HttpStatus> statusPredicate,
                                                       ResponseErrorHandler errorHandler) {
        List<StatusHandler> handlers = append(state.statusHandlers,
                new StatusHandler(Objects.requireNonNull(statusPredicate), Objects.requireNonNull(errorHandler)));
        return with(b -> b.statusHandlers = handlers);
    }

    @Override
    public ReqHelmeClient.Builder requestInterceptor(ClientInterceptor interceptor) {
        List<ClientInterceptor> list = append(state.interceptors, Objects.requireNonNull(interceptor));
        return with(b -> b.interceptors = list);
    }

    @Override
    public ReqHelmeClient.Builder requestInterceptors(Consumer<List<ClientInterceptor>> consumer) {
        List<ClientInterceptor> list = new ArrayList<>(state.interceptors);
        consumer.accept(list);
        List<ClientInterceptor> frozen = List.copyOf(list);
        return with(b -> b.interceptors = frozen);
    }

    @Override
    public ReqHelmeClient.Builder requestInitializer(ClientRequestInitializer initializer) {
        List<ClientRequestInitializer> list = append(state.initializers, Objects.requireNonNull(initializer));
        return with(b -> b.initializers = list);
    }

    @Override
    public ReqHelmeClient.Builder requestInitializers(Consumer<List<ClientRequestInitializer>> consumer) {
        List<ClientRequestInitializer> list = new ArrayList<>(state.initializers);
        consumer.accept(list);
        List<ClientRequestInitializer> frozen = List.copyOf(list);
        return with(b -> b.initializers = frozen);
    }

    @Override
    public ReqHelmeClient.Builder converters(Consumer<List<BodyConverter>> consumer) {
        List<BodyConverter> list = new ArrayList<>(
                state.converters != null ? state.converters : ConverterRegistry.defaults(state.discoverConverters));
        consumer.accept(list);
        List<BodyConverter> frozen = List.copyOf(list);
        return with(b -> b.converters = frozen);
    }

    @Override
    public ReqHelmeClient.Builder requestConverter(BodyConverter converter) {
        List<BodyConverter> list = append(state.requestConverters, Objects.requireNonNull(converter));
        return with(b -> b.requestConverters = list);
    }

    @Override
    public ReqHelmeClient.Builder responseConverter(BodyConverter converter) {
        List<BodyConverter> list = append(state.responseConverters, Objects.requireNonNull(converter));
        return with(b -> b.responseConverters = list);
    }

    @Override
    public ReqHelmeClient.Builder discoverConverters(boolean discover) {
        return with(b -> b.discoverConverters = discover);
    }

    @Override
    public ReqHelmeClient.Builder bufferContent(BiPredicate<URI, HttpMethod> predicate) {
        return with(b -> b.bufferPredicate = predicate);
    }

    @Override
    public ReqHelmeClient.Builder transport(HttpTransport transport) {
        return with(b -> b.transport = transport);
    }

    @Override
    public ReqHelmeClient.Builder timeout(Duration timeout) {
        Duration value = requirePositive(timeout, "timeout");
        return with(b -> b.timeout = value);
    }

    @Override
    public ReqHelmeClient.Builder connectTimeout(Duration connectTimeout) {
        Duration value = requirePositive(connectTimeout, "connectTimeout");
        return withOptions(options -> options.withConnectTimeout(value));
    }

    @Override
    public ReqHelmeClient.Builder readInactivityTimeout(Duration readInactivityTimeout) {
        Duration value = requirePositive(readInactivityTimeout, "readInactivityTimeout");
        return withOptions(options -> options.withReadInactivityTimeout(value));
    }

    @Override
    public ReqHelmeClient.Builder ssl(UnaryOperator<TlsSettings> customizer) {
        Objects.requireNonNull(customizer, "customizer");
        return withOptions(options -> options.withTls(
                Objects.requireNonNull(customizer.apply(options.tls()), "customizer returned null")));
    }

    @Override
    public ReqHelmeClient.Builder sslContext(SSLContext sslContext) {
        Objects.requireNonNull(sslContext, "sslContext");
        return ssl(tls -> tls.sslContext(sslContext));
    }

    @Override
    public ReqHelmeClient.Builder proxy(ProxySettings proxy) {
        Objects.requireNonNull(proxy, "proxy");
        return withOptions(options -> options.withProxy(proxy));
    }

    @Override
    public ReqHelmeClient.Builder http2(boolean enabled) {
        return withOptions(options -> options.withHttp2(enabled));
    }

    @Override
    public ReqHelmeClient.Builder maxResponseBodySize(long bytes) {
        return withOptions(options -> options.withMaxResponseBodyBytes(bytes));
    }

    @Override
    public ReqHelmeClient.Builder transportOptions(TransportOptions options) {
        Objects.requireNonNull(options, "options");
        return with(b -> b.transportOptions = options);
    }

    @Override
    public ReqHelmeClient.Builder redirects(RedirectPolicy policy) {
        Objects.requireNonNull(policy, "policy");
        return with(b -> b.redirectPolicy = policy);
    }

    private DefaultClientBuilder withOptions(UnaryOperator<TransportOptions> change) {
        TransportOptions current = state.transportOptions != null ? state.transportOptions : TransportOptions.DEFAULTS;
        TransportOptions updated;
        try {
            updated = change.apply(current);
        } catch (IllegalStateException | IllegalArgumentException e) {
            throw new ReqHelmeConfigurationException(e.getMessage(), e);
        }
        return with(b -> b.transportOptions = updated);
    }

    @Override
    public ReqHelmeClient.Builder maxConcurrentRequests(int max) {
        if (max < 1) {
            throw new IllegalArgumentException("maxConcurrentRequests must be >= 1");
        }
        return with(b -> b.maxConcurrentRequests = max);
    }

    @Override
    public ReqHelmeClient.Builder maxQueuedRequests(int max) {
        if (max < 0) {
            throw new IllegalArgumentException("maxQueuedRequests must be >= 0");
        }
        return with(b -> b.maxQueuedRequests = max);
    }

    @Override
    public ReqHelmeClient.Builder executor(Executor executor) {
        return with(b -> b.executor = executor);
    }

    @Override
    public ReqHelmeClient.Builder lifecycleListener(LifecycleListener listener) {
        LifecycleListener value = listener == null ? LifecycleListener.NOOP : listener;
        return with(b -> b.listener = value);
    }

    @Override
    public ReqHelmeClient.Builder clock(MonotonicClock clock) {
        Objects.requireNonNull(clock, "clock");
        return with(b -> b.clock = clock);
    }

    @Override
    public ReqHelmeClient.Builder resourceGroup(ResourceGroup group) {
        Objects.requireNonNull(group, "group");
        if (state.resourceGroups.stream().anyMatch(g -> g.name().equals(group.name()))) {
            throw new ReqHelmeConfigurationException("Duplicate resource group: " + group.name());
        }
        List<ResourceGroup> groups = append(state.resourceGroups, group);
        return with(b -> b.resourceGroups = groups);
    }

    @Override
    public ReqHelmeClient.Builder resourceGroupResolver(ResourceGroupResolver resolver) {
        return with(b -> b.groupResolver = resolver);
    }

    @Override
    public ReqHelmeClient.Builder contextPropagator(ContextPropagator propagator) {
        List<ContextPropagator> list = append(state.contextPropagators, Objects.requireNonNull(propagator));
        return with(b -> b.contextPropagators = list);
    }

    @Override
    public ReqHelmeClient.Builder globalLimiter(ConcurrencyLimiter limiter) {
        return with(b -> b.globalLimiter = limiter);
    }

    @Override
    public ReqHelmeClient.Builder retry() {
        return retry(RetryPolicy.defaults());
    }

    @Override
    public ReqHelmeClient.Builder retry(RetryPolicy policy) {
        RetryPolicy value = policy == null ? RetryPolicy.NONE : policy;
        return with(b -> b.retryPolicy = value);
    }

    @Override
    public ReqHelmeClient.Builder circuitBreaker() {
        return circuitBreaker(CircuitBreakerPolicy.defaults());
    }

    @Override
    public ReqHelmeClient.Builder circuitBreaker(CircuitBreakerPolicy policy) {
        return with(b -> b.circuitBreaker = policy);
    }

    @Override
    public ReqHelmeClient.Builder rateLimit(RateLimitPolicy policy) {
        return with(b -> b.rateLimit = policy);
    }

    @Override
    public ReqHelmeClient.Builder hedging(HedgePolicy policy) {
        return with(b -> b.hedgePolicy = policy);
    }

    @Override
    public ReqHelmeClient.Builder adaptiveConcurrency(AdaptiveConcurrencyPolicy policy) {
        return with(b -> b.adaptiveConcurrency = policy);
    }

    @Override
    public ReqHelmeClient.Builder runtimePolicies(RuntimePolicies policies) {
        return with(b -> b.runtimePolicies = policies);
    }

    @Override
    public ReqHelmeClient.Builder maxConcurrentRequestsPerOrigin(int max) {
        if (max < 1) {
            throw new IllegalArgumentException("maxConcurrentRequestsPerOrigin must be >= 1");
        }
        return with(b -> b.maxConcurrentPerOrigin = max);
    }

    @Override
    public ReqHelmeClient.Builder auth(AuthProvider provider) {
        return with(b -> {
            b.auth = provider;
            b.authHosts = List.of();
        });
    }

    @Override
    public ReqHelmeClient.Builder auth(AuthProvider provider, String... hosts) {
        Objects.requireNonNull(provider, "provider");
        if (hosts.length == 0) {
            throw new IllegalArgumentException("At least one host is required; use auth(provider) to bind to the base URL");
        }
        for (String host : hosts) {
            HostPattern.parse(host);
        }
        List<String> list = List.of(hosts);
        return with(b -> {
            b.auth = provider;
            b.authHosts = list;
        });
    }

    @Override
    public ReqHelmeClient.Builder responseCache(ResponseCache cache) {
        return with(b -> b.responseCache = cache);
    }

    @Override
    public ReqHelmeClient.Builder observer(RequestObserver observer) {
        List<RequestObserver> list = append(state.observers, Objects.requireNonNull(observer, "observer"));
        return with(b -> b.observers = list);
    }

    @Override
    public ReqHelmeClient.Builder logging() {
        return logging(LoggingOptions.defaults());
    }

    @Override
    public ReqHelmeClient.Builder logging(LoggingOptions options) {
        return with(b -> b.logging = options);
    }

    @Override
    public ReqHelmeClient.Builder apply(Function<ReqHelmeClient.Builder, ReqHelmeClient.Builder> customizer) {
        return Objects.requireNonNull(customizer.apply(this), "customizer returned null");
    }

    /**
     * Builder for {@code mutate()}. Equal transport options resolve to the same pooled transport
     * through the registry, so a derived client shares connections without depending on the
     * original client staying open.
     */
    DefaultClientBuilder derive() {
        return this;
    }

    @Override
    public ReqHelmeClient build() {
        UriBuilderFactory factory = state.uriBuilderFactory != null
                ? state.uriBuilderFactory
                : new DefaultUriBuilderFactory(state.baseUrl, state.defaultUriVariables);

        List<BodyConverter> shared = state.converters != null
                ? state.converters
                : ConverterRegistry.defaults(state.discoverConverters);
        ConverterRegistry base = ConverterRegistry.of(shared);

        TransportOptions options = state.transportOptions != null ? state.transportOptions : TransportOptions.DEFAULTS;
        HttpTransport effectiveTransport;
        Runnable releaseTransport;
        if (state.transport != null) {
            if (state.transportOptions != null && !state.transport.ignoresTransportOptions()) {
                throw new ReqHelmeConfigurationException("Transport options (timeouts, TLS, proxy, HTTP version, "
                        + "body size) configure the built-in transport; configure them on the custom transport instead");
            }
            effectiveTransport = state.transport;
            releaseTransport = () -> { };
        } else {
            TransportRegistry.Lease lease = acquireTransport(options, null);
            effectiveTransport = lease.transport();
            releaseTransport = lease.release();
        }

        Executor clientExecutor = state.executor != null ? state.executor : VirtualThreadExecutor.INSTANCE;
        Map<String, ResolvedGroup> groups;
        try {
            groups = resolveGroups(effectiveTransport, options, clientExecutor);
        } catch (RuntimeException e) {
            releaseTransport.run();
            throw e;
        }

        ConcurrencyLimiter clientLimiter = new ConcurrencyLimiter(state.name == null ? "client" : state.name,
                state.adaptiveConcurrency != null ? state.adaptiveConcurrency.initialLimit()
                        : state.maxConcurrentRequests, state.maxQueuedRequests);
        List<RequestObserver> observers = observers();
        if (state.adaptiveConcurrency != null) {
            observers = append(observers, new AdaptiveLimitController(state.adaptiveConcurrency, clientLimiter));
        }
        BreakerRegistry breakers = state.circuitBreaker == null ? null
                : new BreakerRegistry(state.name, state.circuitBreaker, state.clock);
        RateLimiter rateLimiter = state.rateLimit == null ? null : new RateLimiter(state.rateLimit, state.clock);
        ClientConfig config = new ClientConfig(
                state.name,
                factory,
                state.defaultHeaders,
                state.defaultCookies,
                state.defaultApiVersion,
                state.apiVersionInserter,
                state.defaultRequest,
                state.statusHandlers,
                state.sharedExceptionHandlers.merge(state.clientExceptionHandlers),
                state.interceptors,
                state.initializers,
                base.withFirst(state.requestConverters),
                base.withFirst(state.responseConverters),
                state.bufferPredicate,
                effectiveTransport,
                releaseTransport,
                state.redirectPolicy,
                state.timeout,
                clientExecutor,
                clientLimiter,
                state.globalLimiter,
                groups,
                state.groupResolver,
                state.contextPropagators,
                observers,
                state.retryPolicy,
                retryBudget(),
                breakers,
                rateLimiter,
                authBinding(),
                state.responseCache != null ? state.responseCache : InMemoryResponseCache.create(),
                new Deduplicator(),
                state.hedgePolicy,
                new Hedging.Budgets(),
                state.maxConcurrentPerOrigin > 0
                        ? new OriginLimits(state.maxConcurrentPerOrigin, state.maxQueuedRequests) : null,
                state.listener,
                state.clock,
                state.runtimePolicies == null ? null : new RuntimePolicyState(state.runtimePolicies, state.name,
                        state.clock, state.timeout, state.retryPolicy, breakers, rateLimiter, clientLimiter),
                this);
        return new DefaultReqHelmeClient(config);
    }

    private Map<String, ResolvedGroup> resolveGroups(HttpTransport clientTransport, TransportOptions clientOptions,
                                                     Executor clientExecutor) {
        if (state.resourceGroups.isEmpty()) {
            return Map.of();
        }
        Map<String, ResolvedGroup> resolved = new LinkedHashMap<>();
        try {
            for (ResourceGroup group : state.resourceGroups) {
                HttpTransport groupTransport;
                Runnable release = () -> { };
                if (group.transport() != null) {
                    groupTransport = group.transport();
                } else if (group.isSharedConnections() && !group.hasTransportOverrides()) {
                    groupTransport = clientTransport;
                } else {
                    TransportOptions groupOptions;
                    try {
                        groupOptions = group.applyOverrides(clientOptions);
                    } catch (IllegalStateException | IllegalArgumentException e) {
                        throw new ReqHelmeConfigurationException("Resource group '" + group.name() + "': "
                                + e.getMessage(), e);
                    }
                    TransportRegistry.Lease lease = acquireTransport(groupOptions,
                            group.isSharedConnections() ? null : new Object());
                    groupTransport = lease.transport();
                    release = lease.release();
                }
                resolved.put(group.name(), new ResolvedGroup(group.name(), groupTransport, release,
                        group.executor() != null ? group.executor() : clientExecutor,
                        new ConcurrencyLimiter(group.name(), group.maxConcurrentRequests(), group.maxQueuedRequests())));
            }
        } catch (RuntimeException e) {
            resolved.values().forEach(g -> g.release().run());
            throw e;
        }
        return Collections.unmodifiableMap(resolved);
    }

    /** One budget per client, sized from the client's policy (or the defaults when retries are off). */
    private RetryBudget retryBudget() {
        RetryPolicy policy = state.retryPolicy.enabled() ? state.retryPolicy : RetryPolicy.defaults();
        return new RetryBudget(policy.budgetRatio(), policy.budgetMinPerSecond(), state.clock);
    }

    /**
     * Credentials go only to the configured hosts, or to the base URL's origin by default. A client
     * with auth but neither is rejected, so tokens can never follow a dynamic URL to another host.
     */
    private AuthBinding authBinding() {
        if (state.auth == null) {
            return null;
        }
        List<HostPattern> hosts = new ArrayList<>();
        for (String host : state.authHosts) {
            hosts.add(HostPattern.parse(host));
        }
        if (hosts.isEmpty()) {
            if (state.baseUrl == null || UriTemplate.hasVariables(state.baseUrl)) {
                throw new ReqHelmeConfigurationException("auth(provider) binds credentials to the base URL; set a "
                        + "concrete base URL or list the allowed hosts with auth(provider, hosts...)");
            }
            URI base = URI.create(state.baseUrl);
            int port = UriSchemes.effectivePort(base);
            hosts.add(HostPattern.parse(base.getScheme() + "://" + base.getHost() + ":" + port));
        }
        return new AuthBinding(state.auth, List.copyOf(hosts));
    }

    private List<RequestObserver> observers() {
        if (state.logging == null) {
            return state.observers;
        }
        return append(state.observers, new LoggingObserver(state.logging));
    }

    private static TransportRegistry.Lease acquireTransport(TransportOptions options, Object isolationKey) {
        try {
            return TransportRegistry.SHARED.acquire(options, isolationKey);
        } catch (IllegalStateException e) {
            throw new ReqHelmeConfigurationException(e.getMessage(), e);
        }
    }

    private static <T> List<T> append(List<T> list, T item) {
        List<T> copy = new ArrayList<>(list.size() + 1);
        copy.addAll(list);
        copy.add(item);
        return List.copyOf(copy);
    }

    static void requireCookieName(String name) {
        if (!HttpHeaders.isToken(name)) {
            throw new IllegalArgumentException("Invalid cookie name: " + name);
        }
    }

    static Map<String, List<String>> deepCopy(Map<String, List<String>> source) {
        Map<String, List<String>> copy = new LinkedHashMap<>();
        source.forEach((cookie, values) -> copy.put(cookie, new ArrayList<>(values)));
        return copy;
    }

    private static Map<String, List<String>> freeze(Map<String, List<String>> source) {
        Map<String, List<String>> frozen = new LinkedHashMap<>();
        source.forEach((cookie, values) -> frozen.put(cookie, List.copyOf(values)));
        return Collections.unmodifiableMap(frozen);
    }

    private static Duration requirePositive(Duration value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}

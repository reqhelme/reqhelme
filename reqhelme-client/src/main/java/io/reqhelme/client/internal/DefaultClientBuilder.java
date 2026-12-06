package io.reqhelme.client.internal;

import io.reqhelme.client.ApiVersionInserter;
import io.reqhelme.client.ReqHelmeClient;
import io.reqhelme.client.convert.BodyConverter;
import io.reqhelme.client.convert.ConverterRegistry;
import io.reqhelme.client.error.ExceptionHandlers;
import io.reqhelme.client.error.ExceptionMapper;
import io.reqhelme.client.error.ResponseErrorHandler;
import io.reqhelme.client.http.HttpHeaders;
import io.reqhelme.client.http.HttpMethod;
import io.reqhelme.client.http.HttpStatus;
import io.reqhelme.client.interceptor.ClientInterceptor;
import io.reqhelme.client.interceptor.ClientRequestInitializer;
import io.reqhelme.client.transport.HttpTransport;
import io.reqhelme.client.transport.jdk.JdkHttpTransport;
import io.reqhelme.client.uri.DefaultUriBuilderFactory;
import io.reqhelme.client.uri.UriBuilderFactory;
import io.reqhelme.core.ConcurrencyLimiter;
import io.reqhelme.core.MonotonicClock;
import io.reqhelme.core.event.LifecycleListener;
import io.reqhelme.core.exception.ReqHelmeConfigurationException;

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
        HttpTransport inheritedTransport;
        Duration timeout = DEFAULT_TIMEOUT;
        Duration connectTimeout;
        Duration readInactivityTimeout;
        int maxConcurrentRequests = DEFAULT_MAX_CONCURRENT;
        int maxQueuedRequests = DEFAULT_MAX_QUEUED;
        Executor executor;
        LifecycleListener listener = LifecycleListener.NOOP;
        MonotonicClock clock = MonotonicClock.system();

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
            copy.inheritedTransport = inheritedTransport;
            copy.timeout = timeout;
            copy.connectTimeout = connectTimeout;
            copy.readInactivityTimeout = readInactivityTimeout;
            copy.maxConcurrentRequests = maxConcurrentRequests;
            copy.maxQueuedRequests = maxQueuedRequests;
            copy.executor = executor;
            copy.listener = listener;
            copy.clock = clock;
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
        return with(b -> b.connectTimeout = value);
    }

    @Override
    public ReqHelmeClient.Builder readInactivityTimeout(Duration readInactivityTimeout) {
        Duration value = requirePositive(readInactivityTimeout, "readInactivityTimeout");
        return with(b -> b.readInactivityTimeout = value);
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
    public ReqHelmeClient.Builder apply(Function<ReqHelmeClient.Builder, ReqHelmeClient.Builder> customizer) {
        return Objects.requireNonNull(customizer.apply(this), "customizer returned null");
    }

    /** Builder for {@code mutate()}: shares the existing transport unless transport settings change. */
    DefaultClientBuilder derive(HttpTransport existingTransport) {
        if (state.transport != null) {
            return this;
        }
        return with(b -> {
            b.inheritedTransport = existingTransport;
            b.connectTimeout = null;
            b.readInactivityTimeout = null;
        });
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

        HttpTransport effectiveTransport;
        boolean owned;
        boolean customTimeouts = state.connectTimeout != null || state.readInactivityTimeout != null;
        if (state.transport != null) {
            if (customTimeouts) {
                throw new ReqHelmeConfigurationException(
                        "connectTimeout/readInactivityTimeout configure the default transport; "
                                + "configure them on the custom transport instead");
            }
            effectiveTransport = state.transport;
            owned = false;
        } else if (customTimeouts) {
            JdkHttpTransport.Options defaults = JdkHttpTransport.Options.DEFAULTS;
            effectiveTransport = JdkHttpTransport.create(new JdkHttpTransport.Options(
                    state.connectTimeout != null ? state.connectTimeout : defaults.connectTimeout(),
                    state.readInactivityTimeout != null ? state.readInactivityTimeout : defaults.readInactivityTimeout(),
                    defaults.http2()));
            owned = true;
        } else if (state.inheritedTransport != null) {
            effectiveTransport = state.inheritedTransport;
            owned = false;
        } else {
            effectiveTransport = JdkHttpTransport.shared();
            owned = false;
        }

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
                owned,
                state.timeout,
                state.executor != null ? state.executor : VirtualThreadExecutor.INSTANCE,
                new ConcurrencyLimiter(state.name == null ? "client" : state.name, state.maxConcurrentRequests,
                        state.maxQueuedRequests),
                state.listener,
                state.clock,
                this);
        return new DefaultReqHelmeClient(config);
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

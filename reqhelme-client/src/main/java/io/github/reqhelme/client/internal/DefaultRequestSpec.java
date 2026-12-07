package io.github.reqhelme.client.internal;

import io.github.reqhelme.client.ConvertibleResponse;
import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.observe.LoggingObserver;
import io.github.reqhelme.client.observe.LoggingOptions;
import io.github.reqhelme.client.observe.Redactor;
import io.github.reqhelme.client.observe.RequestObserver;
import io.github.reqhelme.client.observe.RequestSummary;
import io.github.reqhelme.client.resilience.HedgePolicy;
import io.github.reqhelme.client.resilience.RateLimiter;
import io.github.reqhelme.client.resilience.RetryPolicy;
import io.github.reqhelme.client.RequestResult;
import io.github.reqhelme.client.auth.AuthProvider;
import io.github.reqhelme.client.cache.CacheFallbackTrigger;
import io.github.reqhelme.client.context.ContextPropagator;
import io.github.reqhelme.client.convert.MultipartData;
import io.github.reqhelme.client.transport.HttpTransport;
import io.github.reqhelme.client.convert.BodyConverter;
import io.github.reqhelme.client.convert.ConversionHints;
import io.github.reqhelme.client.convert.ConverterRegistry;
import io.github.reqhelme.client.convert.TypeRef;
import io.github.reqhelme.client.error.ExceptionHandlers;
import io.github.reqhelme.client.error.ExceptionMapper;
import io.github.reqhelme.client.error.HttpStatusException;
import io.github.reqhelme.client.error.RequestContext;
import io.github.reqhelme.client.error.ResponseErrorHandler;
import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.client.http.ClientResponse;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.client.http.HttpStatus;
import io.github.reqhelme.client.http.MediaType;
import io.github.reqhelme.client.http.RequestBody;
import io.github.reqhelme.client.http.ResponseEntity;
import io.github.reqhelme.client.http.StreamingBody;
import io.github.reqhelme.client.http.UriSchemes;
import io.github.reqhelme.client.interceptor.ClientInterceptor;
import io.github.reqhelme.client.interceptor.ClientRequestInitializer;
import io.github.reqhelme.client.orchestration.RequestScope;
import io.github.reqhelme.client.uri.UriBuilder;
import io.github.reqhelme.core.CancellationReason;
import io.github.reqhelme.core.Deadline;
import io.github.reqhelme.core.DeadlineScheduler;
import io.github.reqhelme.core.ExecutionContext;
import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.Registration;
import io.github.reqhelme.core.RequestPriority;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.AdmissionRejectedException;
import io.github.reqhelme.core.exception.ConversionException;
import io.github.reqhelme.core.exception.ExecutorRejectedException;
import io.github.reqhelme.core.exception.ReqHelmeConfigurationException;
import io.github.reqhelme.core.exception.ReqHelmeCancelledException;
import io.github.reqhelme.core.exception.ReqHelmeException;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.lang.reflect.Type;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

final class DefaultRequestSpec implements ReqHelmeClient.RequestBodyUriSpec {

    /** A fallback that only returns a prepared value may finish this much after the deadline. */
    private static final long IMMEDIATE_FALLBACK_NANOS = TimeUnit.MILLISECONDS.toNanos(10);

    private static final Object UNSET = new Object();
    private static final DateTimeFormatter HTTP_DATE =
            DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).withZone(ZoneOffset.UTC);
    private static final int DRAIN_LIMIT = 64 * 1024;

    private final ClientConfig config;
    private final HttpMethod method;
    private final HttpHeaders headers = new HttpHeaders();
    private final Set<String> removedHeaders = new LinkedHashSet<>();
    private final Map<String, List<String>> cookies;
    private final Map<String, Object> attributes = new LinkedHashMap<>();
    private final Map<String, Object> hints = new LinkedHashMap<>();
    private final List<BodyConverter> requestConverters = new ArrayList<>(0);
    private final List<BodyConverter> responseConverters = new ArrayList<>(0);

    private URI uri;
    private String uriTemplate;
    private ExceptionHandlers.Builder requestExceptionHandlers;
    private ExceptionHandlers requestLevelHandlers = ExceptionHandlers.empty();
    private Object apiVersion = UNSET;
    private Object body;
    private Type bodyType;
    private StreamingBody streamingBody;
    private long contentLength = -1;
    private Duration timeout;
    private Executor executor;
    private String resourceGroupName;
    private LoggingOptions requestLogging;
    private RetryPolicy requestRetry;
    private AuthProvider requestAuth;
    private CacheSettings cacheSettings = CacheSettings.NONE;
    private boolean noAuth;
    private boolean idempotent;
    private Duration recoveryBudget;
    private RequestScope scope;
    private HedgePolicy requestHedge;
    private boolean noHedge;
    private RequestPriority priority = RequestPriority.NORMAL;

    DefaultRequestSpec(ClientConfig config, HttpMethod method) {
        this.config = config;
        this.method = method;
        this.cookies = DefaultClientBuilder.deepCopy(config.defaultCookies());
        if (config.defaultRequest() != null) {
            config.defaultRequest().accept(this);
        }
    }

    @Override
    public ReqHelmeClient.RequestBodySpec uri(URI uri) {
        this.uri = config.uriFactory().resolve(Objects.requireNonNull(uri, "uri"));
        this.uriTemplate = null;
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec uri(String uriTemplate, Object... uriVariables) {
        this.uri = config.uriFactory().expand(uriTemplate, uriVariables);
        this.uriTemplate = uriTemplate;
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec uri(String uriTemplate, Map<String, ?> uriVariables) {
        this.uri = config.uriFactory().expand(uriTemplate, uriVariables);
        this.uriTemplate = uriTemplate;
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec uri(String uriTemplate, Function<UriBuilder, URI> uriFunction) {
        this.uri = uriFunction.apply(config.uriFactory().uriString(uriTemplate));
        this.uriTemplate = uriTemplate;
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec uri(Function<UriBuilder, URI> uriFunction) {
        this.uri = uriFunction.apply(config.uriFactory().builder());
        this.uriTemplate = null;
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec accept(MediaType... acceptableMediaTypes) {
        headers.setAccept(List.of(acceptableMediaTypes));
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec acceptCharset(Charset... acceptableCharsets) {
        StringBuilder value = new StringBuilder();
        for (Charset charset : acceptableCharsets) {
            if (!value.isEmpty()) {
                value.append(", ");
            }
            value.append(charset.name().toLowerCase(Locale.ROOT));
        }
        headers.set(HttpHeaders.ACCEPT_CHARSET, value.toString());
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec apiVersion(Object version) {
        this.apiVersion = version;
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec attribute(String name, Object value) {
        attributes.put(name, value);
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec attributes(Consumer<Map<String, Object>> attributesConsumer) {
        attributesConsumer.accept(attributes);
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec cookie(String name, String value) {
        DefaultClientBuilder.requireCookieName(name);
        cookies.computeIfAbsent(name, k -> new ArrayList<>(1)).add(Objects.requireNonNull(value, "value"));
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec cookies(Consumer<Map<String, List<String>>> cookiesConsumer) {
        cookiesConsumer.accept(cookies);
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec header(String headerName, String... headerValues) {
        for (String value : headerValues) {
            headers.add(headerName, value);
        }
        removedHeaders.remove(headerName.toLowerCase(Locale.ROOT));
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec headers(Consumer<HttpHeaders> headersConsumer) {
        headersConsumer.accept(headers);
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec removeHeader(String headerName) {
        headers.remove(headerName);
        removedHeaders.add(headerName.toLowerCase(Locale.ROOT));
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec ifModifiedSince(ZonedDateTime ifModifiedSince) {
        headers.set(HttpHeaders.IF_MODIFIED_SINCE, HTTP_DATE.format(ifModifiedSince));
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec ifNoneMatch(String... ifNoneMatches) {
        headers.set(HttpHeaders.IF_NONE_MATCH, String.join(", ", ifNoneMatches));
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec timeout(Duration timeout) {
        Objects.requireNonNull(timeout, "timeout");
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        this.timeout = timeout;
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec executor(Executor executor) {
        this.executor = executor;
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec resourceGroup(String name) {
        this.resourceGroupName = Objects.requireNonNull(name, "name");
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec auth(AuthProvider provider) {
        this.requestAuth = Objects.requireNonNull(provider, "provider");
        this.noAuth = false;
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec cache(Duration ttl) {
        requireGet("cache");
        cacheSettings = cacheSettings.withTtl(requirePositive(ttl, "ttl"));
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec cacheFallback(Duration maxAge) {
        return cacheFallback(maxAge, CacheFallbackTrigger.TIMEOUT);
    }

    @Override
    public ReqHelmeClient.RequestBodySpec cacheFallback(Duration maxAge, CacheFallbackTrigger... triggers) {
        requireGet("cacheFallback");
        if (triggers.length == 0) {
            throw new IllegalArgumentException("At least one fallback trigger is required");
        }
        cacheSettings = cacheSettings.withFallback(requirePositive(maxAge, "maxAge"), Set.of(triggers));
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec cachePartition(String partition) {
        cacheSettings = cacheSettings.withPartition(Objects.requireNonNull(partition, "partition"));
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec deduplicate() {
        requireGet("deduplicate");
        cacheSettings = cacheSettings.withDeduplication();
        return this;
    }

    private void requireGet(String feature) {
        if (!HttpMethod.GET.equals(method)) {
            throw new ReqHelmeConfigurationException(feature + " is only allowed for GET requests, not " + method);
        }
    }

    private static Duration requirePositive(Duration value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec noAuth() {
        this.noAuth = true;
        this.requestAuth = null;
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec retry(RetryPolicy policy) {
        this.requestRetry = Objects.requireNonNull(policy, "policy");
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec idempotent() {
        this.idempotent = true;
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec hedge(HedgePolicy policy) {
        this.requestHedge = Objects.requireNonNull(policy, "policy");
        this.noHedge = false;
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec priority(RequestPriority priority) {
        this.priority = Objects.requireNonNull(priority, "priority");
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec noHedge() {
        this.noHedge = true;
        this.requestHedge = null;
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec idempotencyKey(String key) {
        Objects.requireNonNull(key, "key");
        if (key.isBlank() || key.chars().anyMatch(c -> c < 0x20 || c == 0x7f)) {
            throw new IllegalArgumentException("Idempotency key must be non-blank and contain no control characters");
        }
        headers.set(HttpHeaders.IDEMPOTENCY_KEY, key);
        this.idempotent = true;
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec recoveryBudget(Duration budget) {
        Objects.requireNonNull(budget, "budget");
        if (budget.isNegative() || budget.isZero()) {
            throw new IllegalArgumentException("recoveryBudget must be positive");
        }
        this.recoveryBudget = budget;
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec logging() {
        return logging(LoggingOptions.defaults());
    }

    @Override
    public ReqHelmeClient.RequestBodySpec logging(LoggingOptions options) {
        this.requestLogging = Objects.requireNonNull(options, "options");
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec converter(BodyConverter converter) {
        requestConverters.add(Objects.requireNonNull(converter));
        responseConverters.add(converter);
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec responseConverter(BodyConverter converter) {
        responseConverters.add(Objects.requireNonNull(converter));
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec requestConverter(BodyConverter converter) {
        requestConverters.add(Objects.requireNonNull(converter));
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec contentLength(long contentLength) {
        if (contentLength < 0) {
            throw new IllegalArgumentException("contentLength must be >= 0");
        }
        this.contentLength = contentLength;
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec contentType(MediaType contentType) {
        headers.setContentType(contentType);
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec body(Object body) {
        if (body instanceof StreamingBody streaming) {
            return body(streaming);
        }
        this.body = body;
        this.bodyType = body == null ? null : body.getClass();
        this.streamingBody = null;
        return this;
    }

    @Override
    public <T> ReqHelmeClient.RequestBodySpec body(T body, TypeRef<T> type) {
        this.body = body;
        this.bodyType = type.getType();
        this.streamingBody = null;
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec body(StreamingBody body) {
        this.streamingBody = Objects.requireNonNull(body, "body");
        this.body = null;
        this.bodyType = null;
        return this;
    }

    @Override
    public ReqHelmeClient.RequestBodySpec hint(String key, Object value) {
        hints.put(key, value);
        return this;
    }

    @Override
    public <E extends Throwable> ReqHelmeClient.RequestBodySpec exceptionHandler(Class<E> type,
                                                                              ExceptionMapper<? super E> mapper) {
        if (requestExceptionHandlers == null) {
            requestExceptionHandlers = ExceptionHandlers.builder();
        }
        requestExceptionHandlers.add(ExceptionHandlers.Scope.REQUEST, null, type, mapper);
        requestLevelHandlers = requestExceptionHandlers.build();
        return this;
    }

    @Override
    public <E extends Throwable> ReqHelmeClient.RequestBodySpec exceptionHandler(
            Class<E> type, Function<? super E, ? extends RuntimeException> mapper) {
        Objects.requireNonNull(mapper, "mapper");
        return exceptionHandler(type, (ExceptionMapper<E>) (exception, context) -> mapper.apply(exception));
    }

    @Override
    public ReqHelmeClient.ResponseSpec retrieve() {
        return new DefaultResponseSpec();
    }

    @Override
    public <T> T exchange(ReqHelmeClient.ExchangeFunction<T> exchangeFunction, boolean close) {
        Objects.requireNonNull(exchangeFunction, "exchangeFunction");
        return execute(null, (request, response, context) ->
                exchangeFunction.exchange(request, new DefaultConvertibleResponse(request, response)), close);
    }

    @Override
    public <T> T exchangeForRequiredValue(ReqHelmeClient.RequiredValueExchangeFunction<T> exchangeFunction,
                                          boolean close) {
        T result = exchange(exchangeFunction, close);
        if (result == null) {
            throw new IllegalStateException("Exchange function returned null");
        }
        return result;
    }

    @Override
    public <T> CompletableFuture<T> exchangeAsync(ReqHelmeClient.ExchangeFunction<T> exchangeFunction) {
        Objects.requireNonNull(exchangeFunction, "exchangeFunction");
        return executeAsync(null, (request, response, context) ->
                exchangeFunction.exchange(request, new DefaultConvertibleResponse(request, response)), null);
    }

    @FunctionalInterface
    private interface ResponseHandler<T> {
        T handle(ClientRequest request, ClientResponse response, ExecutionContext context) throws IOException;
    }

    private Duration totalTimeout() {
        if (timeout != null) {
            return timeout;
        }
        return config.runtime() != null ? config.runtime().current().timeout() : config.timeout();
    }

    /** Primary deadline: the total timeout minus any reserved recovery budget. */
    private Deadline newDeadline() {
        Duration total = totalTimeout();
        if (recoveryBudget == null) {
            return Deadline.after(total, config.clock());
        }
        if (recoveryBudget.compareTo(total) >= 0) {
            throw new ReqHelmeConfigurationException("recoveryBudget must be shorter than the timeout");
        }
        return Deadline.after(total.minus(recoveryBudget), config.clock());
    }

    private <T> T execute(Type acceptType, ResponseHandler<T> handler, boolean closeResponse) {
        ResolvedGroup group = resolveGroup();
        scope = RequestScope.current().orElse(null);
        ExecutionContext context = ExecutionContext.start(scoped(newDeadline()), config.listener(),
                ExecutionPhase.ADMISSION);
        context.priority(priority);
        context.armWatchdog(DeadlineScheduler.shared());
        Registration scopeLink = linkScope(context);
        try {
            return run(context, group, acceptType, handler, closeResponse);
        } finally {
            scopeLink.unregister();
        }
    }

    private Deadline scoped(Deadline own) {
        return scope == null ? own : own.earliest(scope.deadlineOn(own.clock()));
    }

    /** Cancels the request with its scope; the scope's deadline is already part of the request's. */
    private Registration linkScope(ExecutionContext context) {
        if (scope == null) {
            return Registration.NOOP;
        }
        RequestScope owner = scope;
        return owner.cancellation().onCancel(() -> context.cancellation().cancel(
                owner.cancellation().reason() == CancellationReason.DEADLINE
                        ? CancellationReason.DEADLINE : CancellationReason.PARENT));
    }

    /**
     * Async execution. {@code onFailure}, when present, turns a failure into a value (used by
     * {@code toResultAsync}) so the returned future still cancels the request.
     */
    private <T> CompletableFuture<T> executeAsync(Type acceptType, ResponseHandler<T> handler,
                                                  BiFunction<ExecutionContext, RuntimeException, T> onFailure) {
        ResolvedGroup group = resolveGroup();
        scope = RequestScope.current().orElse(null);
        ExecutionContext context = ExecutionContext.start(scoped(newDeadline()), config.listener(),
                ExecutionPhase.QUEUED);
        context.priority(priority);
        ReqHelmeFuture<T> future = new ReqHelmeFuture<>(context);
        // The caller is completed at the deadline even if the worker is stuck in user code.
        // Handlers are user code, so they run on a virtual thread rather than the shared deadline timer.
        if (cacheSettings.fallbackMaxAge() == null) {
            context.cancellation().onCancel(() -> VirtualThreadExecutor.INSTANCE.execute(
                    () -> complete(future, context, mapException(context.failureFor(null), context), onFailure)));
        }
        context.armWatchdog(DeadlineScheduler.shared());
        Registration scopeLink = linkScope(context);
        future.whenComplete((value, failure) -> scopeLink.unregister());

        List<ContextPropagator.Snapshot> snapshots = captureContext();
        Executor target = executor != null ? executor : group != null ? group.executor() : config.executor();
        try {
            target.execute(() -> {
                List<ContextPropagator.Scope> scopes = restoreContext(snapshots);
                try {
                    future.complete(run(context, group, acceptType, handler, true));
                } catch (RuntimeException e) {
                    complete(future, context, e, onFailure);
                } catch (Throwable t) {
                    future.completeExceptionally(t);
                } finally {
                    closeScopes(scopes);
                }
            });
        } catch (RejectedExecutionException e) {
            ExecutorRejectedException rejected = new ExecutorRejectedException(context.requestId(), e);
            context.complete(rejected);
            complete(future, context, mapException(rejected, context), onFailure);
        }
        return future;
    }

    private static <T> void complete(CompletableFuture<T> future, ExecutionContext context, RuntimeException failure,
                                     BiFunction<ExecutionContext, RuntimeException, T> onFailure) {
        if (onFailure == null) {
            future.completeExceptionally(failure);
            return;
        }
        try {
            future.complete(onFailure.apply(context, failure));
        } catch (RuntimeException fallbackFailure) {
            future.completeExceptionally(fallbackFailure);
        }
    }

    private List<ContextPropagator.Snapshot> captureContext() {
        List<ContextPropagator> propagators = config.contextPropagators();
        if (propagators.isEmpty()) {
            return List.of();
        }
        List<ContextPropagator.Snapshot> snapshots = new ArrayList<>(propagators.size());
        for (ContextPropagator propagator : propagators) {
            snapshots.add(propagator.capture());
        }
        return snapshots;
    }

    private static List<ContextPropagator.Scope> restoreContext(List<ContextPropagator.Snapshot> snapshots) {
        if (snapshots.isEmpty()) {
            return List.of();
        }
        List<ContextPropagator.Scope> scopes = new ArrayList<>(snapshots.size());
        try {
            for (ContextPropagator.Snapshot snapshot : snapshots) {
                scopes.add(snapshot.restore());
            }
        } catch (RuntimeException e) {
            closeScopes(scopes);
            throw e;
        }
        return scopes;
    }

    private static void closeScopes(List<ContextPropagator.Scope> scopes) {
        for (int i = scopes.size() - 1; i >= 0; i--) {
            try {
                scopes.get(i).close();
            } catch (RuntimeException ignored) {
                // one failing propagator must not prevent restoring the others
            }
        }
    }

    private ResolvedGroup resolveGroup() {
        String name = resourceGroupName;
        if (name == null && config.groupResolver() != null) {
            name = config.groupResolver().resolve(method, uri, Collections.unmodifiableMap(attributes));
        }
        if (name == null) {
            return null;
        }
        ResolvedGroup group = config.resourceGroups().get(name);
        if (group == null) {
            throw new ReqHelmeConfigurationException("Unknown resource group: " + name);
        }
        return group;
    }

    private <T> T run(ExecutionContext context, ResolvedGroup group, Type acceptType, ResponseHandler<T> handler,
                      boolean closeResponse) {
        AdmissionPermits permit = null;
        ClientRequest request = null;
        ClientResponse response = null;
        HandedOverResponse handedOver = null;
        RuntimeException normalized = null;
        RuntimeException failure = null;
        ExecutionState state = new ExecutionState();
        try {
            context.enterPhase(ExecutionPhase.ADMISSION);
            permit = AdmissionPermits.acquire(group != null ? group.limiter() : config.limiter(),
                    config.globalLimiter(), context);

            context.enterPhase(ExecutionPhase.PREPARE);
            ClientRequest.Builder builder = prepare(context, acceptType);

            context.enterPhase(ExecutionPhase.SERIALIZE);
            builder.body(serialize(builder.headers(), context.requestId()));
            Object version = effectiveApiVersion();
            if (version != null) {
                config.apiVersionInserter().insertVersion(version, builder.headers());
            }
            for (ClientRequestInitializer initializer : config.initializers()) {
                initializer.initialize(builder);
            }
            request = builder.build();
            context.checkActive();

            context.enterPhase(ExecutionPhase.AWAIT_RESPONSE);
            response = new Chain(context, group != null ? group.transport() : config.transport(), 0,
                    new AtomicBoolean(), state).proceed(request);
            context.responseStatus(response.status().value());
            // A stored response served after a timeout is immediate and was the agreed recovery.
            if (!state.servedFallback()) {
                context.checkActive();
            }

            context.enterPhase(ExecutionPhase.READ_BODY);
            if (!closeResponse) {
                ClientRequest sentRequest = request;
                ClientResponse received = response;
                handedOver = new HandedOverResponse(response, permit, context, error -> observe(context, group,
                        sentRequest, received, error instanceof RuntimeException r ? r : null, null, state));
                response = handedOver;
                permit = null;
            }
            T result = handler.handle(request, response, context);
            // A result produced after the deadline is discarded: the deadline outcome wins.
            if (!state.servedFallback()) {
                context.checkActive();
            }
            return result;
        } catch (Throwable t) {
            normalized = Failures.translate(t, context);
            failure = mapException(normalized, context);
            if (handedOver != null) {
                handedOver.fail(failure);
            }
            throw failure;
        } finally {
            if (handedOver == null) {
                if (response != null) {
                    response.close();
                }
                if (permit != null) {
                    permit.close();
                }
                context.complete(failure);
                observe(context, group, request, response, normalized, failure, state);
            }
        }
    }

    /**
     * Notifies observers once the request is complete. Skipped entirely when nothing observes, so
     * the summary costs nothing by default.
     */
    private void observe(ExecutionContext context, ResolvedGroup group, ClientRequest request,
                         ClientResponse response, RuntimeException normalized, RuntimeException mapped,
                         ExecutionState state) {
        List<RequestObserver> observers = config.observers();
        LoggingObserver requestLogger = requestLogging == null ? null : new LoggingObserver(requestLogging);
        if (observers.isEmpty() && requestLogger == null) {
            return;
        }
        RequestSummary summary = null;
        RequestSummary withHeaders = null;
        for (RequestObserver observer : observers) {
            if (requestLogger != null && observer instanceof LoggingObserver) {
                continue;
            }
            if (observer instanceof LoggingObserver logger && logger.wantsHeaders()
                    && logger.redactor() != Redactor.defaults()) {
                notify(observer, summarize(context, group, request, response, normalized, mapped, state, true,
                        logger.redactor()));
            } else if (observer.wantsHeaders()) {
                withHeaders = withHeaders != null ? withHeaders
                        : summarize(context, group, request, response, normalized, mapped, state, true,
                        Redactor.defaults());
                notify(observer, withHeaders);
            } else {
                summary = summary != null ? summary
                        : summarize(context, group, request, response, normalized, mapped, state, false, null);
                notify(observer, summary);
            }
        }
        if (requestLogger != null) {
            notify(requestLogger, summarize(context, group, request, response, normalized, mapped, state,
                    requestLogger.wantsHeaders(), requestLogging.redactor()));
        }
    }

    private static void notify(RequestObserver observer, RequestSummary summary) {
        try {
            observer.onComplete(summary);
        } catch (RuntimeException ignored) {
            // observability must never break a request
        }
    }

    private RequestSummary summarize(ExecutionContext context, ResolvedGroup group, ClientRequest request,
                                     ClientResponse response, RuntimeException normalized, RuntimeException mapped,
                                     ExecutionState state, boolean includeHeaders, Redactor redactor) {
        boolean recovered = state.servedFallback() && normalized == null && mapped == null;
        RuntimeException cause = recovered ? state.recoveredFrom : normalized != null ? normalized : mapped;
        int status = context.responseStatus();
        RequestSummary.Outcome outcome = recovered ? RequestSummary.Outcome.RECOVERED : switch (cause) {
            case null -> RequestSummary.Outcome.SUCCESS;
            case HttpStatusException e -> RequestSummary.Outcome.HTTP_ERROR;
            case ReqHelmeTimeoutException e -> RequestSummary.Outcome.TIMEOUT;
            case ReqHelmeCancelledException e -> RequestSummary.Outcome.CANCELLED;
            case AdmissionRejectedException e -> RequestSummary.Outcome.REJECTED;
            case ExecutorRejectedException e -> RequestSummary.Outcome.REJECTED;
            default -> RequestSummary.Outcome.FAILED;
        };
        RemoteOutcome remote = cause instanceof ReqHelmeException reqHelme ? reqHelme.getRemoteOutcome()
                : cause != null ? RemoteOutcome.UNKNOWN
                : status == 202 ? RemoteOutcome.ACCEPTED : RemoteOutcome.SUCCESS;
        RuntimeException shown = !recovered && mapped != null ? mapped : cause;
        RequestSummary.Failure failureInfo = shown == null ? null
                : new RequestSummary.Failure(shown.getClass().getName(), Redactor.sanitize(shown.getMessage()));
        URI target = request != null ? request.uri() : uri;
        return new RequestSummary(context.requestId(), config.clientName(), group == null ? null : group.name(),
                method, target == null ? "<unresolved>" : ClientRequest.redactedUri(target).replace("?<redacted>", ""),
                uriTemplate, status, outcome, remote, failureInfo,
                Instant.now().minusNanos(context.elapsedNanos()), context.elapsed(), context.phaseDurations(),
                context.attempts(), state.source,
                includeHeaders && request != null ? redactor.redact(request.headers()) : null,
                includeHeaders && response != null ? redactor.redact(response.headers()) : null);
    }

    private RuntimeException mapException(RuntimeException failure, ExecutionContext context) {
        ExceptionHandlers requestLevel = requestLevelHandlers;
        if (requestLevel.isEmpty() && config.exceptionHandlers().isEmpty()) {
            return failure;
        }
        RequestContext requestContext = new DefaultRequestContext(context, config.clientName(), method,
                uri, uriTemplate, attributes);
        ExceptionHandlers.Registration registration = requestLevel.resolve(failure, requestContext);
        if (registration == null) {
            registration = config.exceptionHandlers().resolve(failure, requestContext);
        }
        if (registration == null) {
            return failure;
        }
        RuntimeException mapped;
        try {
            mapped = registration.mapper().map(failure, requestContext);
        } catch (RuntimeException handlerFailure) {
            handlerFailure.addSuppressed(failure);
            return handlerFailure;
        }
        if (mapped == null || mapped == failure) {
            return failure;
        }
        if (!hasCause(mapped, failure)) {
            mapped.addSuppressed(failure);
        }
        return mapped;
    }

    private static boolean hasCause(Throwable throwable, Throwable cause) {
        Throwable current = throwable.getCause();
        for (int depth = 0; current != null && depth < 10; depth++) {
            if (current == cause) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private ClientRequest.Builder prepare(ExecutionContext context, Type acceptType) {
        URI target = uri != null ? uri : config.uriFactory().builder().build();
        validateTarget(target);

        HttpHeaders merged = config.defaultHeaders().copy();
        if (scope != null) {
            merged.setAll(scope.headers());
        }
        merged.setAll(headers);
        removedHeaders.forEach(merged::remove);

        String cookieHeader = cookieHeader();
        if (!cookieHeader.isEmpty()) {
            String existing = merged.getFirst(HttpHeaders.COOKIE);
            merged.set(HttpHeaders.COOKIE, existing == null ? cookieHeader : existing + "; " + cookieHeader);
        }

        Object version = effectiveApiVersion();
        if (version != null) {
            target = config.apiVersionInserter().insertVersion(version, target);
        }

        if (acceptType != null && !merged.contains(HttpHeaders.ACCEPT)) {
            List<MediaType> acceptable = readConverters().readableMediaTypes(acceptType);
            if (!acceptable.isEmpty()) {
                merged.setAccept(acceptable);
            }
        }

        ClientRequest.Builder builder = ClientRequest.builder(method, target)
                .requestId(context.requestId())
                .headers(merged);
        if (scope != null) {
            builder.attributes().putAll(scope.attributes());
        }
        builder.attributes().putAll(attributes);
        if (uriTemplate != null) {
            builder.attributes().put(ClientRequest.URI_TEMPLATE_ATTRIBUTE, uriTemplate);
        }
        return builder;
    }

    private AuthProvider effectiveAuth(URI target) {
        if (noAuth) {
            return null;
        }
        if (requestAuth != null) {
            return requestAuth;
        }
        AuthBinding binding = config.auth();
        return binding != null && binding.allows(target) ? binding.provider() : null;
    }

    private Object effectiveApiVersion() {
        Object version = apiVersion == UNSET ? config.defaultApiVersion() : apiVersion;
        if (version != null && config.apiVersionInserter() == null) {
            throw new ReqHelmeConfigurationException("An API version was set but no ApiVersionInserter is configured");
        }
        return version;
    }

    private static void validateTarget(URI target) {
        String scheme = target.getScheme();
        if (!target.isAbsolute() || target.getHost() == null) {
            throw new ReqHelmeConfigurationException("Request URI must be absolute (set a base URL or use an absolute URI)");
        }
        if (!UriSchemes.isHttp(scheme)) {
            throw new ReqHelmeConfigurationException("Unsupported URI scheme: " + scheme);
        }
    }

    private String cookieHeader() {
        StringBuilder sb = new StringBuilder();
        cookies.forEach((name, values) -> {
            for (String value : values) {
                if (!sb.isEmpty()) {
                    sb.append("; ");
                }
                sb.append(name).append('=').append(value);
            }
        });
        return sb.toString();
    }

    private RequestBody serialize(HttpHeaders requestHeaders, String requestId) {
        if (streamingBody != null) {
            defaultContentType(requestHeaders, MediaType.APPLICATION_OCTET_STREAM);
            return RequestBody.ofStream(streamingBody, contentLength);
        }
        if (body == null) {
            return RequestBody.empty();
        }
        if (body instanceof Path path) {
            defaultContentType(requestHeaders, MediaType.APPLICATION_OCTET_STREAM);
            return RequestBody.ofFile(path);
        }
        if (body instanceof InputStream stream) {
            defaultContentType(requestHeaders, MediaType.APPLICATION_OCTET_STREAM);
            return RequestBody.ofStream(stream::transferTo, contentLength);
        }
        if (body instanceof MultipartData multipart) {
            MultipartWriter writer = new MultipartWriter(multipart, writeConverters(), conversionHints());
            requestHeaders.setContentType(writer.contentType());
            if (writer.hasStreamingParts()) {
                return RequestBody.ofStream(writer::writeTo, -1);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(1024);
            try {
                writer.writeTo(out);
            } catch (IOException e) {
                throw new ConversionException(ConversionException.Direction.SERIALIZE,
                        "Failed to write multipart body", e, requestId);
            }
            return RequestBody.ofBytes(out.toByteArray());
        }

        MediaType requested;
        try {
            requested = requestHeaders.getContentType();
        } catch (IllegalArgumentException e) {
            throw new ReqHelmeConfigurationException("Invalid Content-Type header", e);
        }
        ConverterRegistry.WriteSelection selection = writeConverters().findWriter(bodyType, requested);
        if (selection == null) {
            throw new ConversionException(ConversionException.Direction.SERIALIZE,
                    "No converter for request body type " + bodyType.getTypeName()
                            + (requested != null ? " and content type " + requested : ""), null, requestId);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(256);
        try {
            selection.converter().write(body, bodyType, selection.contentType(), out, conversionHints());
        } catch (ReqHelmeException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new ConversionException(ConversionException.Direction.SERIALIZE,
                    "Failed to write request body as " + selection.contentType(), e, requestId);
        }
        if (requested == null) {
            requestHeaders.setContentType(selection.contentType());
        }
        byte[] bytes = out.toByteArray();
        if (contentLength >= 0 && contentLength != bytes.length) {
            throw new ReqHelmeConfigurationException("contentLength(" + contentLength
                    + ") does not match the serialized body length " + bytes.length);
        }
        return RequestBody.ofBytes(bytes);
    }

    private static void defaultContentType(HttpHeaders requestHeaders, MediaType mediaType) {
        if (!requestHeaders.contains(HttpHeaders.CONTENT_TYPE)) {
            requestHeaders.setContentType(mediaType);
        }
    }

    private ConverterRegistry writeConverters() {
        return config.writeConverters().withFirst(requestConverters);
    }

    private ConverterRegistry readConverters() {
        return config.readConverters().withFirst(responseConverters);
    }

    private ConversionHints conversionHints() {
        return ConversionHints.of(hints);
    }

    private final class Chain implements ClientInterceptor.Chain {
        private final ExecutionContext context;
        private final HttpTransport transport;
        private final int index;
        private final AtomicBoolean nonRepeatableSent;
        private final ExecutionState state;

        Chain(ExecutionContext context, HttpTransport transport, int index, AtomicBoolean nonRepeatableSent,
              ExecutionState state) {
            this.context = context;
            this.transport = transport;
            this.index = index;
            this.nonRepeatableSent = nonRepeatableSent;
            this.state = state;
        }

        @Override
        public ClientResponse proceed(ClientRequest request) throws IOException {
            context.checkActive();
            List<ClientInterceptor> interceptors = config.interceptors();
            if (index < interceptors.size()) {
                return interceptors.get(index).intercept(request,
                        new Chain(context, transport, index + 1, nonRepeatableSent, state));
            }
            AuthProvider auth = effectiveAuth(request.uri());
            RuntimePolicyState.Effective runtime = config.runtime() == null ? null : config.runtime().current();
            RetryPolicy retry = requestRetry != null ? requestRetry
                    : runtime != null ? runtime.retry() : config.retryPolicy();
            BreakerRegistry breakers = runtime != null ? runtime.breakers() : config.breakers();
            RateLimiter rateLimiter = runtime != null ? runtime.rateLimiter() : config.rateLimiter();
            HedgePolicy hedge = effectiveHedge(request);
            ResponseCaching.NetworkFactory networks = outgoing -> {
                Hedging.Leg attempts = ctx -> Attempts.execute(outgoing, ctx, retry, config.retryBudget(),
                        idempotent, breakers, rateLimiter, auth,
                        sent -> sendFollowingRedirects(ctx, sent));
                return hedge == null ? attempts::send
                        : ctx -> Hedging.execute(ctx, hedge, config.hedgeBudgets().forPolicy(hedge), attempts);
            };
            if (!cacheSettings.active()) {
                return networks.forRequest(request).send(context);
            }
            return ResponseCaching.execute(request, context, cacheSettings, config.responseCache(),
                    config.deduplicator(), auth, state, Clock.systemUTC(), networks);
        }

        private ClientResponse sendFollowingRedirects(ExecutionContext ctx, ClientRequest request)
                throws IOException {
            ClientResponse response = send(ctx, request);
            if (config.redirectPolicy().follow()) {
                response = RedirectFollower.follow(request, response, config.redirectPolicy(), ctx,
                        next -> send(ctx, next));
            }
            return response;
        }

        private ClientResponse send(ExecutionContext ctx, ClientRequest request) throws IOException {
            if (!request.body().repeatable() && !nonRepeatableSent.compareAndSet(false, true)) {
                throw new IllegalStateException("A non-repeatable request body cannot be sent more than once");
            }
            OriginLimits origins = config.originLimits();
            ClientResponse response = origins == null ? transport.execute(request, ctx)
                    : origins.send(request.uri(), ctx, () -> transport.execute(request, ctx));
            if (config.bufferPredicate() != null && config.bufferPredicate().test(request.uri(), request.method())) {
                return BufferedClientResponse.buffer(response);
            }
            return response;
        }
    }

    private HedgePolicy effectiveHedge(ClientRequest request) {
        if (noHedge) {
            return null;
        }
        HedgePolicy policy = requestHedge != null ? requestHedge : config.hedgePolicy();
        if (policy == null) {
            return null;
        }
        boolean replaySafe = idempotent || request.method().isIdempotent()
                || request.headers().contains(HttpHeaders.IDEMPOTENCY_KEY);
        if (replaySafe && request.body().repeatable()) {
            return policy;
        }
        if (requestHedge != null) {
            throw new ReqHelmeConfigurationException("hedge() needs a replay-safe request with a repeatable body");
        }
        return null;
    }

    private void applyStatusHandlers(List<StatusHandler> requestHandlers, ClientRequest request,
                                     ClientResponse response) throws IOException {
        HttpStatus status = response.status();
        for (StatusHandler handler : requestHandlers) {
            if (handler.predicate().test(status)) {
                handler.handler().handle(request, response);
                return;
            }
        }
        for (StatusHandler handler : config.defaultStatusHandlers()) {
            if (handler.predicate().test(status)) {
                handler.handler().handle(request, response);
                return;
            }
        }
        if (status.isError() || !status.isKnownSeries()) {
            throw createException(request, response);
        }
    }

    private HttpStatusException createException(ClientRequest request, ClientResponse response) throws IOException {
        byte[] read = response.body().readNBytes(HttpStatusException.MAX_CAPTURED_BODY_BYTES + 1);
        boolean truncated = read.length > HttpStatusException.MAX_CAPTURED_BODY_BYTES;
        byte[] captured = truncated ? Arrays.copyOf(read, HttpStatusException.MAX_CAPTURED_BODY_BYTES) : read;
        ConverterRegistry readers = readConverters();
        ConversionHints conversionHints = conversionHints();
        return HttpStatusException.create(response.status(), response.headers(), captured, truncated, request,
                (type, contentType, bytes) -> readBytes(readers, type, contentType, bytes, conversionHints,
                        request.requestId()));
    }

    private static Object readBytes(ConverterRegistry readers, Type type, MediaType contentType, byte[] bytes,
                                    ConversionHints conversionHints, String requestId) {
        BodyConverter converter = readers.findReader(type, contentType);
        if (converter == null) {
            throw new ConversionException(ConversionException.Direction.DESERIALIZE,
                    "No converter for error body type " + type.getTypeName() + " and content type " + contentType,
                    null, requestId);
        }
        try {
            return converter.read(type, contentType, new ByteArrayInputStream(bytes), conversionHints);
        } catch (ReqHelmeException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new ConversionException(ConversionException.Direction.DESERIALIZE,
                    "Failed to read error body as " + type.getTypeName(), e, requestId);
        }
    }

    @SuppressWarnings("unchecked")
    private <T> T readBody(ClientRequest request, ClientResponse response, Type type) throws IOException {
        if (type == Void.class || type == void.class || HttpMethod.HEAD.equals(request.method())) {
            return null;
        }
        int status = response.status().value();
        if (status == 204 || status == 304 || response.headers().getContentLength() == 0) {
            return null;
        }
        PushbackInputStream in = new PushbackInputStream(response.body(), 1);
        int first = in.read();
        if (first == -1) {
            return null;
        }
        in.unread(first);

        MediaType contentType;
        try {
            contentType = response.headers().getContentType();
        } catch (IllegalArgumentException e) {
            throw new ConversionException(ConversionException.Direction.DESERIALIZE,
                    "Invalid response Content-Type", e, request.requestId());
        }
        if (contentType == null) {
            contentType = MediaType.APPLICATION_OCTET_STREAM;
        }
        BodyConverter converter = readConverters().findReader(type, contentType);
        if (converter == null) {
            throw new ConversionException(ConversionException.Direction.DESERIALIZE,
                    "No converter for response type " + type.getTypeName() + " and content type " + contentType,
                    null, request.requestId());
        }
        try {
            return (T) converter.read(type, contentType, in, conversionHints());
        } catch (IOException | ReqHelmeException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ConversionException(ConversionException.Direction.DESERIALIZE,
                    "Failed to read response body as " + type.getTypeName(), e, request.requestId());
        }
    }

    private static void drain(ClientResponse response) throws IOException {
        response.body().readNBytes(DRAIN_LIMIT);
    }

    private final class DefaultResponseSpec implements ReqHelmeClient.ResponseSpec {
        private final List<StatusHandler> handlers = new ArrayList<>(1);

        @Override
        public ReqHelmeClient.ResponseSpec onStatus(Predicate<HttpStatus> statusPredicate,
                                                    ResponseErrorHandler errorHandler) {
            handlers.add(new StatusHandler(Objects.requireNonNull(statusPredicate), Objects.requireNonNull(errorHandler)));
            return this;
        }

        @Override
        public ReqHelmeClient.ResponseSpec acceptStatus(int... statusCodes) {
            int[] codes = statusCodes.clone();
            return onStatus(status -> Arrays.stream(codes).anyMatch(code -> code == status.value()),
                    ResponseErrorHandler.ACCEPT);
        }

        @Override
        public ReqHelmeClient.ResponseSpec hint(String key, Object value) {
            hints.put(key, value);
            return this;
        }

        @Override
        public <T> T body(Class<T> bodyType) {
            return execute(bodyType, bodyHandler(bodyType, false), true);
        }

        @Override
        public <T> T body(TypeRef<T> bodyType) {
            return execute(bodyType.getType(), bodyHandler(bodyType.getType(), false), true);
        }

        @Override
        public <T> T requiredBody(Class<T> bodyType) {
            return execute(bodyType, bodyHandler(bodyType, true), true);
        }

        @Override
        public <T> T requiredBody(TypeRef<T> bodyType) {
            return execute(bodyType.getType(), bodyHandler(bodyType.getType(), true), true);
        }

        @Override
        public <T> ResponseEntity<T> toEntity(Class<T> bodyType) {
            return execute(bodyType, entityHandler(bodyType), true);
        }

        @Override
        public <T> ResponseEntity<T> toEntity(TypeRef<T> bodyType) {
            return execute(bodyType.getType(), entityHandler(bodyType.getType()), true);
        }

        @Override
        public ResponseEntity<Void> toBodilessEntity() {
            return execute(null, bodilessHandler(), true);
        }

        @Override
        public <T> CompletableFuture<T> bodyAsync(Class<T> bodyType) {
            return executeAsync(bodyType, bodyHandler(bodyType, false), null);
        }

        @Override
        public <T> CompletableFuture<T> bodyAsync(TypeRef<T> bodyType) {
            return executeAsync(bodyType.getType(), bodyHandler(bodyType.getType(), false), null);
        }

        @Override
        public <T> CompletableFuture<ResponseEntity<T>> toEntityAsync(Class<T> bodyType) {
            return executeAsync(bodyType, entityHandler(bodyType), null);
        }

        @Override
        public <T> CompletableFuture<ResponseEntity<T>> toEntityAsync(TypeRef<T> bodyType) {
            return executeAsync(bodyType.getType(), entityHandler(bodyType.getType()), null);
        }

        @Override
        public CompletableFuture<ResponseEntity<Void>> toBodilessEntityAsync() {
            return executeAsync(null, bodilessHandler(), null);
        }

        @Override
        public <T> T bodyOrElse(Class<T> bodyType, Function<? super RuntimeException, ? extends T> fallback) {
            return recover(() -> body(bodyType), fallback);
        }

        @Override
        public <T> T bodyOrElse(TypeRef<T> bodyType, Function<? super RuntimeException, ? extends T> fallback) {
            return recover(() -> body(bodyType), fallback);
        }

        @Override
        public <T> T bodyOrDefault(Class<T> bodyType, T defaultValue) {
            return recover(() -> body(bodyType), failure -> defaultValue);
        }

        @Override
        public <T> CompletableFuture<T> bodyAsyncOrElse(Class<T> bodyType,
                                                        Function<? super RuntimeException, ? extends T> fallback) {
            Objects.requireNonNull(fallback, "fallback");
            long start = config.clock().nanoTime();
            return executeAsync(bodyType, bodyHandler(bodyType, false),
                    (context, failure) -> applyFallback(failure, fallback, start));
        }

        private <T> T recover(Supplier<T> call,
                              Function<? super RuntimeException, ? extends T> fallback) {
            Objects.requireNonNull(fallback, "fallback");
            long start = config.clock().nanoTime();
            try {
                return call.get();
            } catch (RuntimeException failure) {
                return applyFallback(failure, fallback, start);
            }
        }

        private <T> T applyFallback(RuntimeException failure, Function<? super RuntimeException, ? extends T> fallback,
                                    long start) {
            if (failure instanceof ReqHelmeCancelledException cancelled
                    && cancelled.getReason() != CancellationReason.PARENT) {
                throw failure;
            }
            long fallbackStart = config.clock().nanoTime();
            // the recovery budget is the tail of the total timeout, so it is already part of this
            long allowed = Math.max(0L, start + totalTimeout().toNanos() - fallbackStart) + IMMEDIATE_FALLBACK_NANOS;
            T value;
            try {
                value = fallback.apply(failure);
            } catch (RuntimeException fallbackFailure) {
                if (fallbackFailure != failure) {
                    fallbackFailure.addSuppressed(failure);
                }
                throw fallbackFailure;
            }
            if (config.clock().nanoTime() - fallbackStart > allowed) {
                throw failure;
            }
            return value;
        }

        @Override
        public <T> RequestResult<T> toResult(Class<T> bodyType) {
            return result(bodyType);
        }

        @Override
        public <T> RequestResult<T> toResult(TypeRef<T> bodyType) {
            return result(bodyType.getType());
        }

        @Override
        public <T> CompletableFuture<RequestResult<T>> toResultAsync(Class<T> bodyType) {
            ResponseHandler<T> handler = bodyHandler(bodyType, false);
            return executeAsync(bodyType, (request, response, context) -> {
                T body = handler.handle(request, response, context);
                return RequestResult.of(body, response.status(), response.headers(), null, context.requestId(),
                        context.elapsed(), context.phaseDurations());
            }, this::failureResult);
        }

        private <T> RequestResult<T> result(Type type) {
            ResolvedGroup group = resolveGroup();
            ExecutionContext context = ExecutionContext.start(newDeadline(), config.listener(),
                    ExecutionPhase.ADMISSION);
            context.armWatchdog(DeadlineScheduler.shared());
            ResponseHandler<T> handler = bodyHandler(type, false);
            HttpStatus[] status = new HttpStatus[1];
            HttpHeaders[] responseHeaders = new HttpHeaders[1];
            try {
                T body = run(context, group, type, (request, response, ctx) -> {
                    status[0] = response.status();
                    responseHeaders[0] = response.headers();
                    return handler.handle(request, response, ctx);
                }, true);
                return RequestResult.of(body, status[0], responseHeaders[0], null, context.requestId(),
                        context.elapsed(), context.phaseDurations());
            } catch (RuntimeException e) {
                return failureResult(context, e);
            }
        }

        private <T> RequestResult<T> failureResult(ExecutionContext context, RuntimeException failure) {
            HttpStatus status = null;
            HttpHeaders responseHeaders = null;
            if (failure instanceof HttpStatusException statusException) {
                status = statusException.getStatus();
                responseHeaders = statusException.getResponseHeaders();
            } else if (context.responseStatus() > 0) {
                status = HttpStatus.of(context.responseStatus());
            }
            return RequestResult.of(null, status, responseHeaders, failure, context.requestId(), context.elapsed(),
                    context.phaseDurations());
        }

        private <T> ResponseHandler<T> bodyHandler(Type type, boolean required) {
            List<StatusHandler> snapshot = List.copyOf(handlers);
            return (request, response, context) -> {
                applyStatusHandlers(snapshot, request, response);
                T result = readBody(request, response, type);
                if (required && result == null) {
                    throw new ConversionException(ConversionException.Direction.DESERIALIZE,
                            "Response body is required but was empty", null, request.requestId());
                }
                return result;
            };
        }

        private <T> ResponseHandler<ResponseEntity<T>> entityHandler(Type type) {
            List<StatusHandler> snapshot = List.copyOf(handlers);
            return (request, response, context) -> {
                applyStatusHandlers(snapshot, request, response);
                T result = readBody(request, response, type);
                return new ResponseEntity<>(response.status(), response.headers(), result);
            };
        }

        private ResponseHandler<ResponseEntity<Void>> bodilessHandler() {
            List<StatusHandler> snapshot = List.copyOf(handlers);
            return (request, response, context) -> {
                applyStatusHandlers(snapshot, request, response);
                drain(response);
                return new ResponseEntity<>(response.status(), response.headers(), null);
            };
        }
    }

    private final class DefaultConvertibleResponse implements ConvertibleResponse {
        private final ClientRequest request;
        private final ClientResponse delegate;

        DefaultConvertibleResponse(ClientRequest request, ClientResponse delegate) {
            this.request = request;
            this.delegate = delegate;
        }

        @Override
        public <T> T bodyTo(Class<T> bodyType) throws IOException {
            return readBody(request, delegate, bodyType);
        }

        @Override
        public <T> T bodyTo(TypeRef<T> bodyType) throws IOException {
            return readBody(request, delegate, bodyType.getType());
        }

        @Override
        public HttpStatusException createException() throws IOException {
            return DefaultRequestSpec.this.createException(request, delegate);
        }

        @Override
        public HttpStatus status() {
            return delegate.status();
        }

        @Override
        public HttpHeaders headers() {
            return delegate.headers();
        }

        @Override
        public InputStream body() throws IOException {
            return delegate.body();
        }

        @Override
        public void close() {
            delegate.close();
        }
    }
}

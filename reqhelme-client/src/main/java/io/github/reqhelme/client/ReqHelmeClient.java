package io.github.reqhelme.client;

import io.github.reqhelme.client.auth.AuthProvider;
import io.github.reqhelme.client.cache.CacheFallbackTrigger;
import io.github.reqhelme.client.cache.ResponseCache;
import io.github.reqhelme.client.context.ContextPropagator;
import io.github.reqhelme.client.convert.BodyConverter;
import io.github.reqhelme.client.convert.TypeRef;
import io.github.reqhelme.client.error.ExceptionHandlers;
import io.github.reqhelme.client.error.ExceptionMapper;
import io.github.reqhelme.client.error.ResponseErrorHandler;
import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.client.http.HttpStatus;
import io.github.reqhelme.client.http.MediaType;
import io.github.reqhelme.client.http.ResponseEntity;
import io.github.reqhelme.client.http.StreamingBody;
import io.github.reqhelme.client.interceptor.ClientInterceptor;
import io.github.reqhelme.client.observe.LoggingOptions;
import io.github.reqhelme.client.observe.RequestObserver;
import io.github.reqhelme.client.resilience.AdaptiveConcurrencyPolicy;
import io.github.reqhelme.client.resilience.CircuitBreakerPolicy;
import io.github.reqhelme.client.resilience.HedgePolicy;
import io.github.reqhelme.client.resilience.RateLimitPolicy;
import io.github.reqhelme.client.resilience.RetryPolicy;
import io.github.reqhelme.client.resilience.RuntimePolicies;
import io.github.reqhelme.client.interceptor.ClientRequestInitializer;
import io.github.reqhelme.client.interceptor.HeaderProvider;
import io.github.reqhelme.client.internal.DefaultClientBuilder;
import io.github.reqhelme.client.transport.HttpTransport;
import io.github.reqhelme.client.transport.ProxySettings;
import io.github.reqhelme.client.transport.TlsSettings;
import io.github.reqhelme.client.transport.TransportOptions;
import io.github.reqhelme.client.uri.UriBuilder;
import io.github.reqhelme.client.uri.UriBuilderFactory;
import io.github.reqhelme.core.ConcurrencyLimiter;
import io.github.reqhelme.core.MonotonicClock;
import io.github.reqhelme.core.RequestPriority;
import io.github.reqhelme.core.event.LifecycleListener;

import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.Charset;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * Immutable, thread-safe HTTP client. Create once and reuse; request specs returned by the verb
 * methods are request-local and not thread-safe.
 *
 * <pre>{@code
 * ReqHelmeClient client = ReqHelmeClient.create();
 * String body = client.get().uri("https://example.com/customers/{id}", id).retrieve().body(String.class);
 * }</pre>
 *
 * <p>Every execution is bounded by a hard total deadline (default 30s) that starts at the terminal
 * call ({@code body}, {@code toEntity}, {@code exchange}, ...) and covers admission, preparation,
 * serialization, interceptors, network, response reading and conversion.
 *
 * <p>The API mirrors Spring Framework 7 {@code RestClient} for easy migration.
 */
public interface ReqHelmeClient extends AutoCloseable {

    /** Client with all defaults. */
    static ReqHelmeClient create() {
        return builder().build();
    }

    static ReqHelmeClient create(String baseUrl) {
        return builder().baseUrl(baseUrl).build();
    }

    static ReqHelmeClient create(URI baseUrl) {
        return builder().baseUrl(baseUrl).build();
    }

    static Builder builder() {
        return new DefaultClientBuilder();
    }

    RequestHeadersUriSpec<?> get();

    RequestHeadersUriSpec<?> head();

    RequestHeadersUriSpec<?> delete();

    RequestHeadersUriSpec<?> options();

    RequestBodyUriSpec post();

    RequestBodyUriSpec put();

    RequestBodyUriSpec patch();

    /** Any method, including extension methods. */
    RequestBodyUriSpec method(HttpMethod method);

    /** An immutable, reusable request template with no settings; see {@link RequestTemplate}. */
    RequestTemplate template();

    /**
     * A builder pre-populated with this client's configuration. The derived client shares this
     * client's transport but does not own it: closing the original closes the shared transport.
     */
    Builder mutate();

    /** Releases resources owned by this client (never user-supplied transports/executors). */
    @Override
    void close();

    /**
     * Immutable, thread-safe client builder: every method returns a new builder and leaves the
     * original unchanged, so a base builder can be shared and forked concurrently.
     */
    interface Builder {

        /** Client name, used for client-scoped exception handlers and diagnostics. */
        Builder name(String name);

        /** Shared global/host/client handlers, e.g. one set reused by every client of an application. */
        Builder exceptionHandlers(ExceptionHandlers handlers);

        /** Handler for failures of this client. */
        <E extends Throwable> Builder exceptionHandler(Class<E> type, ExceptionMapper<? super E> mapper);

        <E extends Throwable> Builder exceptionHandler(Class<E> type, Function<? super E, ? extends RuntimeException> mapper);

        /** Handler for requests built with exactly this method and URI template. */
        <E extends Throwable> Builder endpointExceptionHandler(HttpMethod method, String uriTemplate, Class<E> type,
                                                               ExceptionMapper<? super E> mapper);

        Builder baseUrl(String baseUrl);

        Builder baseUrl(URI baseUrl);

        Builder defaultUriVariables(Map<String, ?> defaultUriVariables);

        /** Replaces URI handling entirely (base URL / default variables are then ignored). */
        Builder uriBuilderFactory(UriBuilderFactory uriBuilderFactory);

        Builder defaultHeader(String header, String... values);

        Builder defaultHeaders(Consumer<HttpHeaders> headersConsumer);

        Builder defaultCookie(String cookie, String... values);

        Builder defaultCookies(Consumer<Map<String, List<String>>> cookiesConsumer);

        Builder defaultApiVersion(Object version);

        Builder apiVersionInserter(ApiVersionInserter apiVersionInserter);

        /** Applied to every request spec when it is created. */
        Builder defaultRequest(Consumer<RequestHeadersSpec<?>> defaultRequest);

        Builder defaultStatusHandler(Predicate<HttpStatus> statusPredicate, ResponseErrorHandler errorHandler);

        Builder requestInterceptor(ClientInterceptor interceptor);

        Builder requestInterceptors(Consumer<List<ClientInterceptor>> interceptorsConsumer);

        Builder requestInitializer(ClientRequestInitializer initializer);

        Builder requestInitializers(Consumer<List<ClientRequestInitializer>> initializersConsumer);

        /**
         * Adds headers computed per request by {@code provider}, only for destinations matching
         * {@code hostPatterns} (every destination when none are given). See {@link HeaderProvider}.
         */
        default Builder headerProvider(HeaderProvider provider, String... hostPatterns) {
            return requestInitializer(HeaderProvider.initializer(provider, hostPatterns));
        }

        /**
         * Customizes a copy of the ordered converter list (add, insert, replace, remove). The list starts with
         * the defaults ({@code byte[]}, {@code String}, form data, then discovered converters such as
         * Jackson 3 JSON).
         */
        Builder converters(Consumer<List<BodyConverter>> convertersConsumer);

        /** Converter used only for request bodies, consulted before the shared list. */
        Builder requestConverter(BodyConverter converter);

        /** Converter used only for response bodies, consulted before the shared list. */
        Builder responseConverter(BodyConverter converter);

        /** Whether to add ServiceLoader-discovered converters (default {@code true}). Set before {@link #converters}. */
        Builder discoverConverters(boolean discover);

        /** Buffers matching responses in memory (bounded) so interceptors can read the body repeatedly. */
        Builder bufferContent(BiPredicate<URI, HttpMethod> predicate);

        /** Uses a custom transport. User-supplied transports are never closed by the client. */
        Builder transport(HttpTransport transport);

        /** Hard total deadline per logical request (default 30s). */
        Builder timeout(Duration timeout);

        /** Connect timeout of the default transport (default 5s); always capped by the request deadline. */
        Builder connectTimeout(Duration connectTimeout);

        /** Maximum gap between received body chunks for the default transport (default 15s). */
        Builder readInactivityTimeout(Duration readInactivityTimeout);

        /**
         * TLS settings, e.g. {@code .ssl(tls -> tls.trustStore(privateCa))}. Secure by default;
         * see {@link TlsSettings} for the verification switches and their risks.
         */
        Builder ssl(UnaryOperator<TlsSettings> customizer);

        /** Uses an existing SSLContext as-is. */
        Builder sslContext(SSLContext sslContext);

        /** Proxy settings (default: the JVM proxy configuration). */
        Builder proxy(ProxySettings proxy);

        /** Prefer HTTP/2 with HTTP/1.1 fallback (default {@code true}). */
        Builder http2(boolean enabled);

        /** Responses with larger bodies fail with {@code ResponseTooLargeException} (default: no limit). */
        Builder maxResponseBodySize(long bytes);

        /** Replaces all built-in transport settings at once. */
        Builder transportOptions(TransportOptions options);

        /** Redirect handling (default: redirects are not followed). */
        Builder redirects(RedirectPolicy policy);

        /** Maximum concurrently executing requests of this client (default 100). */
        Builder maxConcurrentRequests(int maxConcurrentRequests);

        /** Maximum callers waiting for admission (default 1000); beyond that requests are rejected. */
        Builder maxQueuedRequests(int maxQueuedRequests);

        /** Executor for async calls (default: library-owned virtual threads; never the common pool). */
        Builder executor(Executor executor);

        Builder lifecycleListener(LifecycleListener listener);

        /** Monotonic clock (tests). */
        Builder clock(MonotonicClock clock);

        /** Registers a named workload group with its own pool, executor and limits. */
        Builder resourceGroup(ResourceGroup group);

        /** Picks a group for requests that did not name one. */
        Builder resourceGroupResolver(ResourceGroupResolver resolver);

        /** Propagates thread-bound context (MDC, tenant, ...) into async executions. */
        Builder contextPropagator(ContextPropagator propagator);

        /**
         * Process-wide admission limit shared with other clients (default: 500 concurrent, 5000 queued,
         * shared by all clients that keep the default). {@code null} disables the global limit for this client.
         */
        Builder globalLimiter(ConcurrencyLimiter limiter);

        /** Retries with the conservative defaults of {@link RetryPolicy#defaults()}. */
        Builder retry();

        /** Retry policy for all requests of this client; {@code null} or {@link RetryPolicy#NONE} disables retries. */
        Builder retry(RetryPolicy policy);

        /** Circuit breaker with {@link CircuitBreakerPolicy#defaults()}. */
        Builder circuitBreaker();

        /** Circuit breaker policy; {@code null} disables it. */
        Builder circuitBreaker(CircuitBreakerPolicy policy);

        /** Client-side rate limit for all attempts of this client; {@code null} disables it. */
        Builder rateLimit(RateLimitPolicy policy);

        /** Hedges replay-safe requests by default (off unless set); see {@link HedgePolicy}. */
        Builder hedging(HedgePolicy policy);

        /**
         * Lets the client's concurrency limit adapt to the downstream service (off unless set);
         * replaces {@code maxConcurrentRequests}. See {@link AdaptiveConcurrencyPolicy}.
         */
        Builder adaptiveConcurrency(AdaptiveConcurrencyPolicy policy);

        /**
         * Policies that can be changed while the client runs (timeout, retry, circuit breaker, rate
         * limit, concurrency limit). Overrides replace this builder's settings until cleared. See
         * {@link RuntimePolicies}.
         */
        Builder runtimePolicies(RuntimePolicies policies);

        /**
         * Limits concurrent sends per origin ({@code scheme://host:port}), counted per physical send
         * including retries and redirects (off unless set). Waiting uses {@code maxQueuedRequests}.
         */
        Builder maxConcurrentRequestsPerOrigin(int max);

        /**
         * Authenticates requests to the base URL's origin only. Requests to any other host (for
         * example absolute URLs to third parties) are sent without these credentials.
         */
        Builder auth(AuthProvider provider);

        /** Authenticates requests to these hosts or origins ({@code api.example.com}, {@code *.example.com}, {@code https://host:8443}). */
        Builder auth(AuthProvider provider, String... hosts);

        /** Storage for {@code cache}/{@code cacheFallback} (default: bounded in-memory cache per client). */
        Builder responseCache(ResponseCache cache);

        /** Receives a summary of every completed request (metrics, custom sinks). */
        Builder observer(RequestObserver observer);

        /** Logs a readable summary of every request (table format, timings, no headers or bodies). */
        Builder logging();

        /** Logs request summaries with these options; {@code null} turns client logging off. */
        Builder logging(LoggingOptions options);

        /** Applies a reusable customization, e.g. {@code builder.apply(ReqHelmeJackson.jsonMapper(mapper))}. */
        Builder apply(Function<Builder, Builder> customizer);

        ReqHelmeClient build();
    }

    /** URI selection. Request specs are single-use and must not be shared between threads. */
    interface UriSpec<S extends RequestHeadersSpec<?>> {

        /** Absolute URI, or a relative one resolved against the base URL. Used as-is (no further encoding). */
        S uri(URI uri);

        /** Template with positional variables (values are strictly encoded). */
        S uri(String uri, Object... uriVariables);

        /** Template with named variables (values are strictly encoded). */
        S uri(String uri, Map<String, ?> uriVariables);

        S uri(String uri, Function<UriBuilder, URI> uriFunction);

        S uri(Function<UriBuilder, URI> uriFunction);
    }

    /** Headers, attributes and terminal operations. */
    interface RequestHeadersSpec<S extends RequestHeadersSpec<S>> {

        S accept(MediaType... acceptableMediaTypes);

        S acceptCharset(Charset... acceptableCharsets);

        /** API version for this request (requires an {@link ApiVersionInserter}); {@code null} removes the default. */
        S apiVersion(Object version);

        /** Request attribute (never sent over the wire). */
        S attribute(String name, Object value);

        S attributes(Consumer<Map<String, Object>> attributesConsumer);

        S cookie(String name, String value);

        /** Mutable cookies of this request, pre-populated with the client defaults. */
        S cookies(Consumer<Map<String, List<String>>> cookiesConsumer);

        /** Adds header values (request values replace client defaults with the same name). */
        S header(String headerName, String... headerValues);

        S headers(Consumer<HttpHeaders> headersConsumer);

        /** Removes a header, including one inherited from client defaults. */
        S removeHeader(String headerName);

        S ifModifiedSince(ZonedDateTime ifModifiedSince);

        S ifNoneMatch(String... ifNoneMatches);

        /** Hard total deadline for this request (overrides the client default). */
        S timeout(Duration timeout);

        /** Executor for this request's async execution. */
        S executor(Executor executor);

        /** Runs this request in a configured resource group (pool, executor, limits). */
        S resourceGroup(String name);

        /** Authenticates this request with the given provider, whatever its destination. */
        S auth(AuthProvider provider);

        /** Sends this request without the client's credentials. */
        S noAuth();

        /**
         * GET only. Returns a stored response younger than {@code ttl} without any network call;
         * otherwise calls the network and stores a successful (200) response. The TTL is yours to
         * choose; nothing is cached by default.
         */
        S cache(Duration ttl);

        /**
         * GET only. Always calls the network first. If the call times out, the newest stored
         * successful response younger than {@code maxAge} is returned instead and the request is
         * reported as {@code RECOVERED}, keeping the original failure. Serving it never renews it.
         */
        S cacheFallback(Duration maxAge);

        /** {@link #cacheFallback(Duration)} for the given failure kinds (default: timeouts only). */
        S cacheFallback(Duration maxAge, CacheFallbackTrigger... triggers);

        /** Separates cached and deduplicated responses by tenant or principal, e.g. {@code cachePartition(tenantId)}. */
        S cachePartition(String partition);

        /** GET only. Identical concurrent requests share one execution; each caller keeps its own deadline. */
        S deduplicate();

        /** Retry policy for this request only. */
        S retry(RetryPolicy policy);

        /**
         * Hedges this request (see {@link HedgePolicy}). Fails at execution if the request is not
         * replay-safe or its body is not repeatable.
         */
        S hedge(HedgePolicy policy);

        /** Turns off the client's default hedging for this request. */
        S noHedge();

        /**
         * Local admission priority while waiting for a client, group or origin permit (default
         * {@code NORMAL}). Has no effect on the server.
         */
        S priority(RequestPriority priority);

        /**
         * Declares this request safe to replay even though its method is not idempotent (for example
         * a POST the server deduplicates). Enables retries after the request may have been sent.
         */
        S idempotent();

        /**
         * Sends {@code Idempotency-Key: key} and treats the request as replay-safe. The same key is
         * sent on every retry. Use a key you can store or derive again (for example from an order
         * id) so the operation can be reconciled or resumed later; servers only deduplicate if they
         * support the header.
         */
        S idempotencyKey(String key);

        /**
         * Reserves part of the total deadline for fallbacks: the request itself gets
         * {@code timeout - budget}, and a fallback can use the rest. The total deadline never grows.
         */
        S recoveryBudget(Duration budget);

        /** Logs this request with default options, even when client logging is off. */
        S logging();

        /** Logs this request with these options instead of the client's logging settings. */
        S logging(LoggingOptions options);

        /** Converter consulted first for this request, in both directions. */
        S converter(BodyConverter converter);

        /** Converter consulted first for this request's response body only. */
        S responseConverter(BodyConverter converter);

        /** Handler for this request only; takes precedence over all other scopes. */
        <E extends Throwable> S exceptionHandler(Class<E> type, ExceptionMapper<? super E> mapper);

        <E extends Throwable> S exceptionHandler(Class<E> type, Function<? super E, ? extends RuntimeException> mapper);

        /** Status-handled extraction. */
        ResponseSpec retrieve();

        /** Raw exchange; the response is closed after the function returns. */
        default <T> T exchange(ExchangeFunction<T> exchangeFunction) {
            return exchange(exchangeFunction, true);
        }

        /**
         * Raw exchange. With {@code close == false} the caller owns the response and must close it;
         * the request's admission permit is held until then and the hard deadline still applies to
         * reads from the body.
         */
        <T> T exchange(ExchangeFunction<T> exchangeFunction, boolean close);

        default <T> T exchangeForRequiredValue(RequiredValueExchangeFunction<T> exchangeFunction) {
            return exchangeForRequiredValue(exchangeFunction, true);
        }

        <T> T exchangeForRequiredValue(RequiredValueExchangeFunction<T> exchangeFunction, boolean close);

        /** Async raw exchange; the response is always closed after the function returns. */
        <T> CompletableFuture<T> exchangeAsync(ExchangeFunction<T> exchangeFunction);
    }

    /** Request body configuration. */
    interface RequestBodySpec extends RequestHeadersSpec<RequestBodySpec> {

        /** Content length for streaming bodies; must match for in-memory bodies. */
        RequestBodySpec contentLength(long contentLength);

        RequestBodySpec contentType(MediaType contentType);

        /**
         * Body object, converted with the registered converters. {@code java.nio.file.Path} is
         * streamed from disk; {@code InputStream} is streamed and non-repeatable.
         */
        RequestBodySpec body(Object body);

        <T> RequestBodySpec body(T body, TypeRef<T> bodyType);

        /** Streaming writer; non-repeatable. */
        RequestBodySpec body(StreamingBody body);

        /** Conversion hint for request and response converters. */
        RequestBodySpec hint(String key, Object value);

        /** Converter consulted first for this request's body only. */
        RequestBodySpec requestConverter(BodyConverter converter);
    }

    interface RequestHeadersUriSpec<S extends RequestHeadersSpec<S>> extends UriSpec<S>, RequestHeadersSpec<S> {
    }

    interface RequestBodyUriSpec extends RequestBodySpec, RequestHeadersUriSpec<RequestBodySpec> {
    }

    /** Status handling and body extraction. Terminal methods execute the request. */
    interface ResponseSpec {

        /** Handles matching statuses; first matching handler wins; request handlers precede client defaults. */
        ResponseSpec onStatus(Predicate<HttpStatus> statusPredicate, ResponseErrorHandler errorHandler);

        /** Treats the given statuses as non-errors (e.g. {@code acceptStatus(404)} for idempotent DELETE). */
        ResponseSpec acceptStatus(int... statusCodes);

        ResponseSpec hint(String key, Object value);

        /** Converted body or {@code null} when empty (204, 304, HEAD, empty content). */
        <T> T body(Class<T> bodyType);

        <T> T body(TypeRef<T> bodyType);

        /** Converted body; throws if the body is empty. */
        <T> T requiredBody(Class<T> bodyType);

        <T> T requiredBody(TypeRef<T> bodyType);

        <T> ResponseEntity<T> toEntity(Class<T> bodyType);

        <T> ResponseEntity<T> toEntity(TypeRef<T> bodyType);

        ResponseEntity<Void> toBodilessEntity();

        /** Async variant; the deadline starts at this call (submission), so queue time counts. */
        <T> CompletableFuture<T> bodyAsync(Class<T> bodyType);

        <T> CompletableFuture<T> bodyAsync(TypeRef<T> bodyType);

        <T> CompletableFuture<ResponseEntity<T>> toEntityAsync(Class<T> bodyType);

        <T> CompletableFuture<ResponseEntity<T>> toEntityAsync(TypeRef<T> bodyType);

        CompletableFuture<ResponseEntity<Void>> toBodilessEntityAsync();

        /**
         * Body, or the fallback's value when the request fails. The fallback is not called for
         * caller cancellation or interruption; it receives the original failure. If it throws, its
         * exception propagates with the original attached as suppressed. With a recovery budget the
         * fallback must finish within the total deadline; a value produced later is discarded and the
         * original failure is thrown.
         */
        <T> T bodyOrElse(Class<T> bodyType, Function<? super RuntimeException, ? extends T> fallback);

        <T> T bodyOrElse(TypeRef<T> bodyType, Function<? super RuntimeException, ? extends T> fallback);

        /** Body, or {@code defaultValue} when the request fails (not on caller cancellation). */
        <T> T bodyOrDefault(Class<T> bodyType, T defaultValue);

        /** Async {@link #bodyOrElse}; cancelling the returned future cancels the request. */
        <T> CompletableFuture<T> bodyAsyncOrElse(Class<T> bodyType,
                                                 Function<? super RuntimeException, ? extends T> fallback);

        /** Never throws for request failures; the failure, status and timings are in the result. */
        <T> RequestResult<T> toResult(Class<T> bodyType);

        <T> RequestResult<T> toResult(TypeRef<T> bodyType);

        <T> CompletableFuture<RequestResult<T>> toResultAsync(Class<T> bodyType);
    }

    /** Raw exchange callback. */
    @FunctionalInterface
    interface ExchangeFunction<T> {
        T exchange(ClientRequest request, ConvertibleResponse response) throws IOException;
    }

    /** Raw exchange callback that must return a non-null value. */
    @FunctionalInterface
    interface RequiredValueExchangeFunction<T> extends ExchangeFunction<T> {
    }
}

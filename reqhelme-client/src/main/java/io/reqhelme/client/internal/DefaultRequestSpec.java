package io.reqhelme.client.internal;

import io.reqhelme.client.ApiVersionInserter;
import io.reqhelme.client.ConvertibleResponse;
import io.reqhelme.client.ReqHelmeClient;
import io.reqhelme.client.convert.BodyConverter;
import io.reqhelme.client.convert.ConversionHints;
import io.reqhelme.client.convert.ConverterRegistry;
import io.reqhelme.client.convert.TypeRef;
import io.reqhelme.client.error.ExceptionHandlers;
import io.reqhelme.client.error.ExceptionMapper;
import io.reqhelme.client.error.HttpStatusException;
import io.reqhelme.client.error.RequestContext;
import io.reqhelme.client.error.ResponseErrorHandler;
import io.reqhelme.client.http.ClientRequest;
import io.reqhelme.client.http.ClientResponse;
import io.reqhelme.client.http.HttpHeaders;
import io.reqhelme.client.http.HttpMethod;
import io.reqhelme.client.http.HttpStatus;
import io.reqhelme.client.http.MediaType;
import io.reqhelme.client.http.RequestBody;
import io.reqhelme.client.http.ResponseEntity;
import io.reqhelme.client.http.StreamingBody;
import io.reqhelme.client.interceptor.ClientInterceptor;
import io.reqhelme.client.interceptor.ClientRequestInitializer;
import io.reqhelme.client.uri.UriBuilder;
import io.reqhelme.core.ConcurrencyLimiter;
import io.reqhelme.core.Deadline;
import io.reqhelme.core.DeadlineScheduler;
import io.reqhelme.core.ExecutionContext;
import io.reqhelme.core.ExecutionPhase;
import io.reqhelme.core.exception.ConversionException;
import io.reqhelme.core.exception.ExecutorRejectedException;
import io.reqhelme.core.exception.ReqHelmeConfigurationException;
import io.reqhelme.core.exception.ReqHelmeException;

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
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

final class DefaultRequestSpec implements ReqHelmeClient.RequestBodyUriSpec {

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
    private Object apiVersion = UNSET;
    private Object body;
    private Type bodyType;
    private StreamingBody streamingBody;
    private long contentLength = -1;
    private Duration timeout;
    private Executor executor;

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
                exchangeFunction.exchange(request, new DefaultConvertibleResponse(request, response)));
    }

    @FunctionalInterface
    private interface ResponseHandler<T> {
        T handle(ClientRequest request, ClientResponse response, ExecutionContext context) throws IOException;
    }

    private Deadline newDeadline() {
        return Deadline.after(timeout != null ? timeout : config.timeout(), config.clock());
    }

    private <T> T execute(Type acceptType, ResponseHandler<T> handler, boolean closeResponse) {
        ExecutionContext context = ExecutionContext.start(newDeadline(), config.listener(), ExecutionPhase.ADMISSION);
        context.armWatchdog(DeadlineScheduler.shared());
        return run(context, acceptType, handler, closeResponse);
    }

    private <T> CompletableFuture<T> executeAsync(Type acceptType, ResponseHandler<T> handler) {
        ExecutionContext context = ExecutionContext.start(newDeadline(), config.listener(), ExecutionPhase.QUEUED);
        ReqHelmeFuture<T> future = new ReqHelmeFuture<>(context);
        // The caller is completed at the deadline even if the worker is stuck in user code.
        // Handlers are user code, so they run on a virtual thread rather than the shared deadline timer.
        context.cancellation().onCancel(() -> VirtualThreadExecutor.INSTANCE.execute(
                () -> future.completeExceptionally(mapException(context.failureFor(null), context))));
        context.armWatchdog(DeadlineScheduler.shared());
        Executor target = executor != null ? executor : config.executor();
        try {
            target.execute(() -> {
                try {
                    future.complete(run(context, acceptType, handler, true));
                } catch (Throwable t) {
                    future.completeExceptionally(t);
                }
            });
        } catch (RejectedExecutionException e) {
            ExecutorRejectedException rejected = new ExecutorRejectedException(context.requestId(), e);
            context.complete(rejected);
            future.completeExceptionally(rejected);
        }
        return future;
    }

    private <T> T run(ExecutionContext context, Type acceptType, ResponseHandler<T> handler, boolean closeResponse) {
        ConcurrencyLimiter.Permit permit = null;
        ClientResponse response = null;
        HandedOverResponse handedOver = null;
        RuntimeException failure = null;
        try {
            context.enterPhase(ExecutionPhase.ADMISSION);
            permit = config.limiter().acquire(context);

            context.enterPhase(ExecutionPhase.PREPARE);
            ClientRequest.Builder builder = prepare(context, acceptType);

            context.enterPhase(ExecutionPhase.SERIALIZE);
            builder.body(serialize(builder.headers(), context.requestId()));
            for (ClientRequestInitializer initializer : config.initializers()) {
                initializer.initialize(builder);
            }
            ClientRequest request = builder.build();
            context.checkActive();

            context.enterPhase(ExecutionPhase.AWAIT_RESPONSE);
            response = new Chain(context, 0, new AtomicBoolean()).proceed(request);
            context.responseStatus(response.status().value());
            context.checkActive();

            context.enterPhase(ExecutionPhase.READ_BODY);
            if (!closeResponse) {
                handedOver = new HandedOverResponse(response, permit, context);
                response = handedOver;
                permit = null;
            }
            T result = handler.handle(request, response, context);
            // A result produced after the deadline is discarded: the deadline outcome wins.
            context.checkActive();
            return result;
        } catch (Throwable t) {
            failure = mapException(Failures.translate(t, context), context);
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
            }
        }
    }

    private RuntimeException mapException(RuntimeException failure, ExecutionContext context) {
        ExceptionHandlers requestLevel = requestExceptionHandlers == null
                ? ExceptionHandlers.empty() : requestExceptionHandlers.build();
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
        merged.setAll(headers);
        removedHeaders.forEach(merged::remove);

        String cookieHeader = cookieHeader();
        if (!cookieHeader.isEmpty()) {
            String existing = merged.getFirst(HttpHeaders.COOKIE);
            merged.set(HttpHeaders.COOKIE, existing == null ? cookieHeader : existing + "; " + cookieHeader);
        }

        Object version = apiVersion == UNSET ? config.defaultApiVersion() : apiVersion;
        if (version != null) {
            ApiVersionInserter inserter = config.apiVersionInserter();
            if (inserter == null) {
                throw new ReqHelmeConfigurationException("An API version was set but no ApiVersionInserter is configured");
            }
            target = inserter.insertVersion(version, target);
            inserter.insertVersion(version, merged);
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
        builder.attributes().putAll(attributes);
        return builder;
    }

    private static void validateTarget(URI target) {
        String scheme = target.getScheme();
        if (!target.isAbsolute() || target.getHost() == null) {
            throw new ReqHelmeConfigurationException("Request URI must be absolute (set a base URL or use an absolute URI)");
        }
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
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
        private final int index;
        private final AtomicBoolean nonRepeatableSent;

        Chain(ExecutionContext context, int index, AtomicBoolean nonRepeatableSent) {
            this.context = context;
            this.index = index;
            this.nonRepeatableSent = nonRepeatableSent;
        }

        @Override
        public ClientResponse proceed(ClientRequest request) throws IOException {
            context.checkActive();
            List<ClientInterceptor> interceptors = config.interceptors();
            if (index < interceptors.size()) {
                return interceptors.get(index).intercept(request, new Chain(context, index + 1, nonRepeatableSent));
            }
            if (!request.body().repeatable() && !nonRepeatableSent.compareAndSet(false, true)) {
                throw new IllegalStateException("A non-repeatable request body cannot be sent more than once");
            }
            ClientResponse response = config.transport().execute(request, context);
            if (config.bufferPredicate() != null && config.bufferPredicate().test(request.uri(), request.method())) {
                return BufferedClientResponse.buffer(response);
            }
            return response;
        }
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
            return executeAsync(bodyType, bodyHandler(bodyType, false));
        }

        @Override
        public <T> CompletableFuture<T> bodyAsync(TypeRef<T> bodyType) {
            return executeAsync(bodyType.getType(), bodyHandler(bodyType.getType(), false));
        }

        @Override
        public <T> CompletableFuture<ResponseEntity<T>> toEntityAsync(Class<T> bodyType) {
            return executeAsync(bodyType, entityHandler(bodyType));
        }

        @Override
        public <T> CompletableFuture<ResponseEntity<T>> toEntityAsync(TypeRef<T> bodyType) {
            return executeAsync(bodyType.getType(), entityHandler(bodyType.getType()));
        }

        @Override
        public CompletableFuture<ResponseEntity<Void>> toBodilessEntityAsync() {
            return executeAsync(null, bodilessHandler());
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

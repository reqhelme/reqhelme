package io.github.reqhelme.client.transport.jdk;

import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.client.http.ClientResponse;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpStatus;
import io.github.reqhelme.client.http.RequestBody;
import io.github.reqhelme.client.transport.HttpTransport;
import io.github.reqhelme.client.transport.ProxySettings;
import io.github.reqhelme.client.transport.TransportCapabilities;
import io.github.reqhelme.client.transport.TransportOptions;
import io.github.reqhelme.core.CancellationReason;
import io.github.reqhelme.core.ExecutionContext;
import io.github.reqhelme.core.Registration;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ConversionException;
import io.github.reqhelme.core.exception.ReqHelmeConfigurationException;
import io.github.reqhelme.core.exception.ReqHelmeException;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import io.github.reqhelme.core.exception.TimeoutKind;
import io.github.reqhelme.core.exception.TransportException;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLParameters;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.Authenticator;
import java.net.ConnectException;
import java.net.PasswordAuthentication;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.channels.UnresolvedAddressException;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Default transport built on {@code java.net.http.HttpClient} (zero third-party dependencies).
 *
 * <p>Characteristics (see {@link #capabilities()}): HTTP/2 with HTTP/1.1 fallback, active
 * cancellation through {@code CompletableFuture.cancel}, connection pooling per instance,
 * connect timeout per instance, no separate DNS/TLS timings (reported as unavailable), redirects
 * disabled (destination validation is a ReqHelme concern).
 *
 * <p>Ownership: instances from {@link #create} own their {@code HttpClient} and executor and close
 * them; instances from {@link #wrap} never close the user's client.
 */
public final class JdkHttpTransport implements HttpTransport {

    /** Headers the JDK client manages itself. Content-Length is derived from the body. */
    private static final Set<String> RESTRICTED = Set.of("connection", "content-length", "expect", "host", "upgrade");
    private static final String CLEARTEXT_SCHEME = "http";

    private static final TransportCapabilities CAPABILITIES =
            new TransportCapabilities("jdk-httpclient", true, true, false, false, false);

    private final HttpClient client;
    private final ExecutorService ownedExecutor;
    private final boolean ownsClient;
    private final Duration connectTimeout;
    private final Duration readInactivityTimeout;
    private final long maxResponseBodyBytes;
    private final AtomicBoolean closed = new AtomicBoolean();

    private JdkHttpTransport(HttpClient client, ExecutorService ownedExecutor, boolean ownsClient,
                             Duration connectTimeout, Duration readInactivityTimeout, long maxResponseBodyBytes) {
        this.client = client;
        this.ownedExecutor = ownedExecutor;
        this.ownsClient = ownsClient;
        this.connectTimeout = connectTimeout;
        this.readInactivityTimeout = readInactivityTimeout;
        this.maxResponseBodyBytes = maxResponseBodyBytes;
    }

    /** Transport with default options (connect 5s, read inactivity 15s, secure TLS, JVM proxy). */
    public static JdkHttpTransport create() {
        return create(TransportOptions.DEFAULTS);
    }

    /**
     * Creates a transport that owns its {@code HttpClient}.
     *
     * @throws ReqHelmeConfigurationException for options the JDK client cannot honor (e.g. SOCKS proxies)
     */
    public static JdkHttpTransport create(TransportOptions options) {
        Objects.requireNonNull(options, "options");
        HttpClient.Builder builder = HttpClient.newBuilder()
                .connectTimeout(options.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(options.http2() ? HttpClient.Version.HTTP_2 : HttpClient.Version.HTTP_1_1);
        SSLContext sslContext;
        try {
            sslContext = TlsContexts.context(options.tls());
        } catch (IllegalStateException e) {
            throw new ReqHelmeConfigurationException(e.getMessage(), e);
        }
        if (sslContext != null) {
            builder.sslContext(sslContext);
        }
        SSLParameters sslParameters = TlsContexts.parameters(sslContext, options.tls());
        if (sslParameters != null) {
            builder.sslParameters(sslParameters);
        }
        ProxySettings proxy = options.proxy();
        if (proxy.isDirect()) {
            builder.proxy(HttpClient.Builder.NO_PROXY);
        } else if (proxy.selector() != null) {
            builder.proxy(proxy.selector());
        }
        if (proxy.username() != null) {
            builder.authenticator(new ProxyOnlyAuthenticator(proxy.username(), proxy.password()));
        }
        ExecutorService executor = Executors.newThreadPerTaskExecutor(
                Thread.ofVirtual().name("reqhelme-jdk-http-", 0).factory());
        builder.executor(executor);
        return new JdkHttpTransport(builder.build(), executor, true, options.connectTimeout(),
                options.readInactivityTimeout(), options.maxResponseBodyBytes());
    }

    /** Wraps a user-owned client; it is never closed by ReqHelme. */
    public static JdkHttpTransport wrap(HttpClient client, Duration readInactivityTimeout) {
        Objects.requireNonNull(client, "client");
        return new JdkHttpTransport(client, null, false, client.connectTimeout().orElse(null), readInactivityTimeout,
                -1);
    }

    /** Process-wide shared transport with default options. Never closed by clients. */
    public static JdkHttpTransport shared() {
        return Shared.INSTANCE;
    }

    public Duration connectTimeout() {
        return connectTimeout;
    }

    public Duration readInactivityTimeout() {
        return readInactivityTimeout;
    }

    @Override
    public TransportCapabilities capabilities() {
        return CAPABILITIES;
    }

    @Override
    public ClientResponse execute(ClientRequest request, ExecutionContext context) throws IOException {
        if (closed.get()) {
            throw new IllegalStateException("Transport is closed");
        }
        context.checkActive();
        HttpRequest.Builder builder = HttpRequest.newBuilder(request.uri()).expectContinue(false);
        if (CLEARTEXT_SCHEME.equalsIgnoreCase(request.uri().getScheme())) {
            // HTTP/2 only over TLS: a cleartext h2c upgrade attempt can hold back streamed responses.
            builder.version(HttpClient.Version.HTTP_1_1);
        }
        request.headers().forEach((name, values) -> {
            String lower = name.toLowerCase(Locale.ROOT);
            if (RESTRICTED.contains(lower)) {
                if (!"content-length".equals(lower)) {
                    throw new ReqHelmeConfigurationException("Header '" + name + "' is managed by the transport");
                }
                return;
            }
            for (String value : values) {
                builder.header(name, value);
            }
        });
        builder.method(request.method().name(), publisher(request.body(), context));
        long remaining = context.responseDeadline().remainingNanos();
        boolean bounded = remaining != Long.MAX_VALUE;
        if (bounded) {
            builder.timeout(Duration.ofNanos(Math.max(1L, remaining)));
        }

        CompletableFuture<HttpResponse<Flow.Publisher<List<ByteBuffer>>>> future =
                client.sendAsync(builder.build(), HttpResponse.BodyHandlers.ofPublisher());
        Registration cancelHook = context.cancellation().onCancel(() -> future.cancel(true));
        HttpResponse<Flow.Publisher<List<ByteBuffer>>> response;
        try {
            response = bounded
                    ? future.get(Math.max(1L, context.responseDeadline().remainingNanos()), TimeUnit.NANOSECONDS)
                    : future.get();
        } catch (TimeoutException e) {
            if (context.isAttemptExpired()) {
                future.cancel(true);
                throw context.attemptTimeout(e);
            }
            context.cancellation().cancel(CancellationReason.DEADLINE);
            future.cancel(true);
            throw context.failureFor(e);
        } catch (CancellationException e) {
            throw cancelledFailure(context, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            context.cancellation().cancel(CancellationReason.INTERRUPTED);
            future.cancel(true);
            throw context.failureFor(e);
        } catch (ExecutionException e) {
            throw mapFailure(e.getCause() == null ? e : e.getCause(), context);
        } finally {
            cancelHook.unregister();
        }

        context.responseStatus(response.statusCode());
        HttpHeaders headers = new HttpHeaders();
        response.headers().map().forEach((name, values) -> {
            if (!name.startsWith(":")) {
                headers.addAll(name, values);
            }
        });
        PublisherInputStream body = new PublisherInputStream(context, readInactivityTimeout, maxResponseBodyBytes);
        response.body().subscribe(body);
        Registration bodyHook = context.cancellation().onCancel(body::abort);
        return new JdkClientResponse(HttpStatus.of(response.statusCode()), headers.readOnly(), body, bodyHook);
    }

    private static ReqHelmeException cancelledFailure(ExecutionContext context, Throwable cause) {
        if (!context.cancellation().isCancelled()) {
            context.cancellation().cancel(CancellationReason.CALLER);
        }
        return context.failureFor(cause);
    }

    private ReqHelmeException mapFailure(Throwable cause, ExecutionContext context) {
        if (context.cancellation().isCancelled() || context.deadline().isExpired()) {
            return context.failureFor(cause);
        }
        String id = context.requestId();
        if (cause instanceof HttpConnectTimeoutException) {
            return new ReqHelmeTimeoutException(TimeoutKind.CONNECT, connectTimeout, context.elapsed(), id,
                    context.phase(), RemoteOutcome.NOT_SENT, cause);
        }
        if (cause instanceof HttpTimeoutException && context.isAttemptExpired()) {
            return context.attemptTimeout(cause);
        }
        if (cause instanceof HttpTimeoutException) {
            // the JDK request timeout equals the remaining total deadline
            context.cancellation().cancel(CancellationReason.DEADLINE);
            return context.failureFor(cause);
        }
        if (hasCause(cause, UnresolvedAddressException.class) || hasCause(cause, UnknownHostException.class)) {
            return new TransportException(TransportException.Kind.DNS, "host could not be resolved", cause, id,
                    context.phase(), RemoteOutcome.NOT_SENT);
        }
        if (cause instanceof ConnectException) {
            return new TransportException(TransportException.Kind.CONNECT, String.valueOf(cause.getMessage()), cause,
                    id, context.phase(), RemoteOutcome.NOT_SENT);
        }
        if (hasCause(cause, SSLHandshakeException.class)) {
            return new TransportException(TransportException.Kind.TLS, "TLS handshake failed", cause, id,
                    context.phase(), RemoteOutcome.NOT_SENT);
        }
        if (hasCause(cause, SSLException.class)) {
            return new TransportException(TransportException.Kind.TLS, "TLS failure", cause, id, context.phase(),
                    RemoteOutcome.UNKNOWN);
        }
        if (cause instanceof ReqHelmeException reqHelmeException) {
            return reqHelmeException;
        }
        if (cause instanceof IOException) {
            return new TransportException(TransportException.Kind.IO, String.valueOf(cause.getMessage()), cause, id,
                    context.phase(), RemoteOutcome.UNKNOWN);
        }
        return new TransportException(TransportException.Kind.PROTOCOL, cause.getClass().getName(), cause, id,
                context.phase(), RemoteOutcome.UNKNOWN);
    }

    private static boolean hasCause(Throwable throwable, Class<? extends Throwable> type) {
        Throwable current = throwable;
        for (int depth = 0; current != null && depth < 10; depth++) {
            if (type.isInstance(current)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static HttpRequest.BodyPublisher publisher(RequestBody body, ExecutionContext context) {
        return switch (body) {
            case RequestBody.Empty empty -> HttpRequest.BodyPublishers.noBody();
            case RequestBody.Bytes bytes -> HttpRequest.BodyPublishers.ofByteArray(bytes.bytes());
            case RequestBody.File file -> {
                try {
                    yield HttpRequest.BodyPublishers.ofFile(file.path());
                } catch (FileNotFoundException e) {
                    throw new ConversionException(ConversionException.Direction.SERIALIZE,
                            "Request body file not found", e, context.requestId());
                }
            }
            case RequestBody.Streaming streaming -> {
                HttpRequest.BodyPublisher stream = HttpRequest.BodyPublishers.ofInputStream(
                        () -> StreamingBodyPipe.start(streaming.writer(), context));
                yield streaming.contentLength() >= 0
                        ? HttpRequest.BodyPublishers.fromPublisher(stream, streaming.contentLength())
                        : stream;
            }
        };
    }

    @Override
    public void close() {
        if (this == Shared.INSTANCE || !closed.compareAndSet(false, true)) {
            return;
        }
        if (ownsClient) {
            client.shutdownNow();
            client.close();
        }
        if (ownedExecutor != null) {
            ownedExecutor.shutdownNow();
        }
    }

    /** Supplies proxy credentials only for proxy challenges, never for origin servers. */
    private static final class ProxyOnlyAuthenticator extends Authenticator {
        private final String username;
        private final char[] password;

        ProxyOnlyAuthenticator(String username, char[] password) {
            this.username = username;
            this.password = password;
        }

        @Override
        protected PasswordAuthentication getPasswordAuthentication() {
            if (getRequestorType() != RequestorType.PROXY) {
                return null;
            }
            return new PasswordAuthentication(username, password.clone());
        }
    }

    private static final class Shared {
        static final JdkHttpTransport INSTANCE = create();
    }

    /** Response whose close releases the cancellation hook and the body subscription exactly once. */
    private static final class JdkClientResponse implements ClientResponse {
        private final HttpStatus status;
        private final HttpHeaders headers;
        private final PublisherInputStream body;
        private final Registration bodyHook;
        private final AtomicBoolean closed = new AtomicBoolean();

        JdkClientResponse(HttpStatus status, HttpHeaders headers, PublisherInputStream body, Registration bodyHook) {
            this.status = status;
            this.headers = headers;
            this.body = body;
            this.bodyHook = bodyHook;
        }

        @Override
        public HttpStatus status() {
            return status;
        }

        @Override
        public HttpHeaders headers() {
            return headers;
        }

        @Override
        public InputStream body() {
            return body;
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                bodyHook.unregister();
                body.close();
            }
        }
    }
}

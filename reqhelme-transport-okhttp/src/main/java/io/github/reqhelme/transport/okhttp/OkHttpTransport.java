package io.github.reqhelme.transport.okhttp;

import io.github.reqhelme.client.error.ResponseTooLargeException;
import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.client.http.ClientResponse;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpStatus;
import io.github.reqhelme.client.transport.HttpTransport;
import io.github.reqhelme.client.transport.TransportCapabilities;
import io.github.reqhelme.client.transport.TransportOptions;
import io.github.reqhelme.client.transport.jdk.TransportTls;
import io.github.reqhelme.core.CancellationReason;
import io.github.reqhelme.core.ExecutionContext;
import io.github.reqhelme.core.Registration;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ReqHelmeConfigurationException;
import io.github.reqhelme.core.exception.ReqHelmeException;
import io.github.reqhelme.core.exception.ReqHelmeIOException;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import io.github.reqhelme.core.exception.TimeoutKind;
import io.github.reqhelme.core.exception.TransportException;
import okhttp3.Call;
import okhttp3.ConnectionSpec;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.BufferedSink;

import javax.net.ssl.SSLException;
import javax.net.ssl.SSLHandshakeException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.Proxy;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * {@link HttpTransport} on OkHttp 5.
 *
 * <pre>{@code
 * ReqHelmeClient client = ReqHelmeClient.builder()
 *         .transport(OkHttpTransport.create(TransportOptions.DEFAULTS))
 *         .build();
 * }</pre>
 *
 * <p>OkHttp provides pooling, HTTP/2 and I/O; ReqHelme keeps redirects, retries, admission and
 * deadlines, so OkHttp's own redirect following and connection-failure retries are switched off.
 * Each call's OkHttp call timeout is the request's remaining deadline, which bounds connect, send,
 * wait and the whole body read; cancellation calls {@link Call#cancel()}. Read inactivity, connect
 * timeout, HTTP/2, proxy, TLS settings (trust store, client certificate, verification switches,
 * pins, protocols and cipher suites) and the response size limit come from {@link TransportOptions}.
 * A custom {@code SSLContext} in {@code TlsSettings} is not supported here because OkHttp needs its
 * trust manager; use key and trust stores instead.
 *
 * <p>A transport created with {@link #create} owns its OkHttp client and shuts it down on close;
 * one passed to {@link #wrap} is left alone. Thread-safe.
 */
public final class OkHttpTransport implements HttpTransport {

    private static final TransportCapabilities CAPABILITIES =
            new TransportCapabilities("okhttp", true, true, false, false, true);
    private static final Set<String> MANAGED_HEADERS = Set.of(
            HttpHeaders.CONTENT_LENGTH.toLowerCase(Locale.ROOT), "host", "connection", "transfer-encoding");
    private static final String CANCELED = "Canceled";
    /** OkHttp rejects these methods without a body, so an empty one is sent. */
    private static final Set<String> METHODS_REQUIRING_BODY = Set.of("POST", "PUT", "PATCH", "PROPPATCH", "REPORT");

    private final OkHttpClient client;
    private final long maxResponseBodyBytes;
    private final boolean owned;
    private final AtomicBoolean closed = new AtomicBoolean();

    private OkHttpTransport(OkHttpClient client, long maxResponseBodyBytes, boolean owned) {
        this.client = client;
        this.maxResponseBodyBytes = maxResponseBodyBytes;
        this.owned = owned;
    }

    /** A transport with its own OkHttp client configured from {@code options}. */
    public static OkHttpTransport create(TransportOptions options) {
        Objects.requireNonNull(options, "options");
        OkHttpClient.Builder builder = new OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .connectTimeout(options.connectTimeout())
                .readTimeout(options.readInactivityTimeout() == null ? Duration.ZERO
                        : options.readInactivityTimeout())
                .writeTimeout(Duration.ZERO)
                .callTimeout(Duration.ZERO);
        if (!options.http2()) {
            builder.protocols(List.of(Protocol.HTTP_1_1));
        }
        if (!options.proxy().isJvmDefault()) {
            if (options.proxy().username() != null) {
                throw new ReqHelmeConfigurationException("Proxy credentials are not supported by the OkHttp transport yet");
            }
            if (options.proxy().isDirect()) {
                builder.proxy(Proxy.NO_PROXY);
            } else {
                builder.proxySelector(options.proxy().selector());
            }
        }
        tls(builder, options);
        return new OkHttpTransport(builder.build(), options.maxResponseBodyBytes(), true);
    }

    /**
     * Uses an existing OkHttp client (shared pool and dispatcher); it is not shut down on close.
     * Turn off its redirect following and connection-failure retries, ReqHelme does both.
     */
    public static OkHttpTransport wrap(OkHttpClient client) {
        return new OkHttpTransport(Objects.requireNonNull(client, "client"), -1, false);
    }

    private static void tls(OkHttpClient.Builder builder, TransportOptions options) {
        if (options.tls().sslContext() != null) {
            throw new ReqHelmeConfigurationException("A custom SSLContext cannot be used with the OkHttp transport; "
                    + "configure trust and key stores in TlsSettings instead");
        }
        TransportTls.Material material = TransportTls.material(options.tls());
        if (material != null) {
            builder.sslSocketFactory(material.context().getSocketFactory(), material.trustManager());
        }
        if (!options.tls().verifyHostname()) {
            builder.hostnameVerifier((host, session) -> true);
        }
        if (!options.tls().protocols().isEmpty() || !options.tls().cipherSuites().isEmpty()) {
            ConnectionSpec.Builder spec = new ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS);
            if (!options.tls().protocols().isEmpty()) {
                spec.tlsVersions(options.tls().protocols().toArray(String[]::new));
            }
            if (!options.tls().cipherSuites().isEmpty()) {
                spec.cipherSuites(options.tls().cipherSuites().toArray(String[]::new));
            }
            builder.connectionSpecs(List.of(spec.build(), ConnectionSpec.CLEARTEXT));
        }
    }

    @Override
    public ClientResponse execute(ClientRequest request, ExecutionContext context) throws IOException {
        if (closed.get()) {
            throw new IllegalStateException("Transport is closed");
        }
        context.checkActive();
        Request.Builder builder = new Request.Builder().url(request.uri().toString());
        request.headers().forEach((name, values) -> {
            if (!MANAGED_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                for (String value : values) {
                    builder.addHeader(name, value);
                }
            }
        });
        builder.method(request.method().name(), body(request));
        Call call = client.newCall(builder.build());
        if (context.deadline().isBounded()) {
            call.timeout().timeout(Math.max(1L, context.deadline().remainingNanos()), TimeUnit.NANOSECONDS);
        }
        Registration cancelHook = context.cancellation().onCancel(call::cancel);
        Response response;
        try {
            response = call.execute();
        } catch (IOException e) {
            cancelHook.unregister();
            throw new ReqHelmeIOException(mapFailure(e, context));
        }
        context.responseStatus(response.code());
        HttpHeaders headers = new HttpHeaders();
        for (String name : response.headers().names()) {
            headers.addAll(name, response.headers(name));
        }
        return new OkHttpResponse(HttpStatus.of(response.code()), headers.readOnly(), response, cancelHook, context,
                maxResponseBodyBytes);
    }

    private static RequestBody body(ClientRequest request) {
        String contentType = request.headers().getFirst(HttpHeaders.CONTENT_TYPE);
        MediaType mediaType = contentType == null ? null : MediaType.parse(contentType);
        return switch (request.body()) {
            case io.github.reqhelme.client.http.RequestBody.Empty empty -> permitsBody(request)
                    ? RequestBody.create(new byte[0], mediaType) : null;
            case io.github.reqhelme.client.http.RequestBody.Bytes bytes -> RequestBody.create(bytes.bytes(), mediaType);
            case io.github.reqhelme.client.http.RequestBody.File file -> new RequestBody() {
                @Override
                public MediaType contentType() {
                    return mediaType;
                }

                @Override
                public long contentLength() {
                    return file.contentLength();
                }

                @Override
                public void writeTo(BufferedSink sink) throws IOException {
                    Files.copy(file.path(), sink.outputStream());
                }
            };
            case io.github.reqhelme.client.http.RequestBody.Streaming streaming -> new RequestBody() {
                @Override
                public MediaType contentType() {
                    return mediaType;
                }

                @Override
                public long contentLength() {
                    return streaming.contentLength();
                }

                @Override
                public void writeTo(BufferedSink sink) throws IOException {
                    streaming.writer().writeTo(sink.outputStream());
                }
            };
        };
    }

    private static boolean permitsBody(ClientRequest request) {
        return METHODS_REQUIRING_BODY.contains(request.method().name());
    }

    static ReqHelmeException mapFailure(IOException failure, ExecutionContext context) {
        if (context.cancellation().isCancelled() || context.deadline().isExpired()) {
            if (!context.cancellation().isCancelled()) {
                context.cancellation().cancel(CancellationReason.DEADLINE);
            }
            return context.failureFor(failure);
        }
        String id = context.requestId();
        if (failure instanceof UnknownHostException) {
            return new TransportException(TransportException.Kind.DNS, "host could not be resolved", failure, id,
                    context.phase(), RemoteOutcome.NOT_SENT);
        }
        if (failure instanceof ConnectException) {
            return new TransportException(TransportException.Kind.CONNECT, String.valueOf(failure.getMessage()), failure,
                    id, context.phase(), RemoteOutcome.NOT_SENT);
        }
        if (failure instanceof SocketTimeoutException && String.valueOf(failure.getMessage()).contains("connect")) {
            return new ReqHelmeTimeoutException(TimeoutKind.CONNECT, null, context.elapsed(), id, context.phase(),
                    RemoteOutcome.NOT_SENT, failure);
        }
        if (failure instanceof SocketTimeoutException) {
            return new ReqHelmeTimeoutException(TimeoutKind.READ_INACTIVITY, null, context.elapsed(), id,
                    context.phase(), RemoteOutcome.UNKNOWN, failure);
        }
        if (failure instanceof SSLHandshakeException) {
            return new TransportException(TransportException.Kind.TLS, "TLS handshake failed", failure, id,
                    context.phase(), RemoteOutcome.NOT_SENT);
        }
        if (failure instanceof SSLException) {
            return new TransportException(TransportException.Kind.TLS, "TLS failure", failure, id, context.phase(),
                    RemoteOutcome.UNKNOWN);
        }
        if (failure instanceof InterruptedIOException && CANCELED.equals(failure.getMessage())) {
            context.cancellation().cancel(CancellationReason.CALLER);
            return context.failureFor(failure);
        }
        return new TransportException(TransportException.Kind.IO, String.valueOf(failure.getMessage()), failure, id,
                context.phase(), context.remoteOutcomeNow());
    }

    @Override
    public TransportCapabilities capabilities() {
        return CAPABILITIES;
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true) && owned) {
            client.dispatcher().executorService().shutdown();
            client.connectionPool().evictAll();
        }
    }

    /** Response whose close releases the OkHttp response and the cancellation hook exactly once. */
    private static final class OkHttpResponse implements ClientResponse {
        private final HttpStatus status;
        private final HttpHeaders headers;
        private final Response response;
        private final Registration cancelHook;
        private final InputStream body;
        private final AtomicBoolean closed = new AtomicBoolean();

        OkHttpResponse(HttpStatus status, HttpHeaders headers, Response response, Registration cancelHook,
                       ExecutionContext context, long maxBytes) {
            this.status = status;
            this.headers = headers;
            this.response = response;
            this.cancelHook = cancelHook;
            ResponseBody responseBody = response.body();
            this.body = new MappedStream(responseBody.byteStream(), context, maxBytes);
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
                cancelHook.unregister();
                response.close();
            }
        }
    }

    /** Maps read failures to ReqHelme exceptions and enforces the response size limit. */
    private static final class MappedStream extends FilterInputStream {
        private final ExecutionContext context;
        private final long maxBytes;
        private long read;

        MappedStream(InputStream in, ExecutionContext context, long maxBytes) {
            super(in);
            this.context = context;
            this.maxBytes = maxBytes;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n == -1 ? -1 : one[0] & 0xFF;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n;
            try {
                n = super.read(b, off, len);
            } catch (IOException e) {
                throw new ReqHelmeIOException(mapFailure(e, context));
            }
            if (n > 0 && maxBytes > 0) {
                read += n;
                if (read > maxBytes) {
                    throw new ReqHelmeIOException(new ResponseTooLargeException(maxBytes, context.requestId()));
                }
            }
            return n;
        }
    }
}

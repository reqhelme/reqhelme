package io.github.reqhelme.client.websocket;

import io.github.reqhelme.client.auth.AuthContext;
import io.github.reqhelme.client.auth.AuthProvider;
import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.client.interceptor.HeaderProvider;
import io.github.reqhelme.client.stream.StreamFormatException;
import io.github.reqhelme.core.Deadline;
import io.github.reqhelme.core.DeadlineScheduler;
import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.Registration;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ReqHelmeException;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import io.github.reqhelme.core.exception.TimeoutKind;
import io.github.reqhelme.core.exception.TransportException;

import javax.net.ssl.SSLContext;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Opens WebSocket connections with the same guarantees as ReqHelme HTTP requests: a bounded connect
 * (handshake) time, an idle timeout, bounded message sizes, backpressure towards the server,
 * credentials only for the target URI, and no secrets in exceptions.
 *
 * <pre>{@code
 * WebSocketConnector prices = WebSocketConnector.builder()
 *         .auth(Auth.tokens(oauth2))
 *         .idleTimeout(Duration.ofSeconds(60))
 *         .build();
 *
 * try (WebSocketSession session = prices.connect(URI.create("wss://stream.example.com/prices"), new WebSocketHandler() {
 *     public void onText(WebSocketSession s, String message) { handle(message); }
 * })) {
 *     session.sendText("{\"subscribe\":\"USD/AZN\"}");
 *     session.closeFuture().join();
 * }
 * }</pre>
 *
 * Built on the JDK {@code java.net.http.WebSocket}; each session owns its HTTP client, closed with
 * the session. Thread-safe and reusable once built.
 */
public final class WebSocketConnector {

    private static final AtomicLong IDS = new AtomicLong();
    private static final String ID_PREFIX = "ws-";
    private static final String MESSAGE_TOO_BIG_REASON = "message too big";
    private static final String HANDLER_FAILED_REASON = "handler failed";
    private static final String IDLE_REASON = "idle timeout";
    private static final Set<String> HANDSHAKE_HEADERS = Set.of("connection", "content-length", "expect", "host",
            "upgrade", "sec-websocket-accept", "sec-websocket-extensions", "sec-websocket-key",
            "sec-websocket-protocol", "sec-websocket-version");

    private final Duration connectTimeout;
    private final Duration idleTimeout;
    private final Duration sendTimeout;
    private final int maxMessageBytes;
    private final List<String> subprotocols;
    private final HttpHeaders headers;
    private final List<HeaderProvider> headerProviders;
    private final AuthProvider auth;
    private final SSLContext sslContext;

    private WebSocketConnector(Builder builder) {
        this.connectTimeout = builder.connectTimeout;
        this.idleTimeout = builder.idleTimeout;
        this.sendTimeout = builder.sendTimeout;
        this.maxMessageBytes = builder.maxMessageBytes;
        this.subprotocols = List.copyOf(builder.subprotocols);
        this.headers = builder.headers.copy().readOnly();
        this.headerProviders = List.copyOf(builder.headerProviders);
        this.auth = builder.auth;
        this.sslContext = builder.sslContext;
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * Performs the handshake and returns the open session; events go to {@code handler}.
     *
     * @throws ReqHelmeTimeoutException if the handshake takes longer than {@code connectTimeout}
     * @throws TransportException       if the connection or handshake fails
     */
    public WebSocketSession connect(URI uri, WebSocketHandler handler) {
        Objects.requireNonNull(uri, "uri");
        Objects.requireNonNull(handler, "handler");
        String id = ID_PREFIX + Long.toString(IDS.incrementAndGet(), 36);
        Deadline deadline = Deadline.after(connectTimeout);
        HttpHeaders handshake = handshakeHeaders(id, uri, deadline);

        HttpClient.Builder clientBuilder = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .executor(Executors.newVirtualThreadPerTaskExecutor());
        if (sslContext != null) {
            clientBuilder.sslContext(sslContext);
        }
        HttpClient httpClient = clientBuilder.build();
        WebSocketSession session = new WebSocketSession(id, uri, sendTimeout, httpClient);
        Listener listener = new Listener(session, handler);
        session.onFinish(listener::finished);

        WebSocket.Builder socketBuilder = httpClient.newWebSocketBuilder().connectTimeout(connectTimeout);
        handshake.forEach((name, values) -> {
            if (!HANDSHAKE_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                values.forEach(value -> socketBuilder.header(name, value));
            }
        });
        if (!subprotocols.isEmpty()) {
            socketBuilder.subprotocols(subprotocols.getFirst(),
                    subprotocols.subList(1, subprotocols.size()).toArray(String[]::new));
        }
        CompletableFuture<WebSocket> opening = socketBuilder.buildAsync(uri, listener);
        try {
            WebSocket socket = opening.get(Math.max(1L, deadline.remainingNanos()), TimeUnit.NANOSECONDS);
            session.attach(socket);
            listener.opened();
            return session;
        } catch (TimeoutException e) {
            opening.cancel(true);
            httpClient.shutdownNow();
            throw new ReqHelmeTimeoutException(TimeoutKind.CONNECT, connectTimeout, connectTimeout, id,
                    ExecutionPhase.AWAIT_RESPONSE, RemoteOutcome.UNKNOWN, e);
        } catch (ExecutionException e) {
            httpClient.shutdownNow();
            Throwable cause = e.getCause() == null ? e : e.getCause();
            throw new TransportException(TransportException.Kind.CONNECT, "WebSocket handshake failed ("
                    + cause.getClass().getSimpleName() + ")", cause, id, ExecutionPhase.AWAIT_RESPONSE,
                    RemoteOutcome.UNKNOWN);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            opening.cancel(true);
            httpClient.shutdownNow();
            throw new TransportException(TransportException.Kind.CONNECT, "Interrupted during WebSocket handshake",
                    e, id, ExecutionPhase.AWAIT_RESPONSE, RemoteOutcome.NOT_SENT);
        }
    }

    private HttpHeaders handshakeHeaders(String id, URI uri, Deadline deadline) {
        ClientRequest.Builder request = ClientRequest.builder(HttpMethod.GET, uri).headers(headers);
        for (HeaderProvider provider : headerProviders) {
            HeaderProvider.initializer(provider).initialize(request);
        }
        if (auth != null) {
            auth.apply(request, new AuthContext() {
                @Override
                public String requestId() {
                    return id;
                }

                @Override
                public Deadline deadline() {
                    return deadline;
                }

                @Override
                public URI uri() {
                    return uri;
                }
            });
        }
        return request.headers();
    }

    private final class Listener implements WebSocket.Listener {

        private final WebSocketSession session;
        private final WebSocketHandler handler;
        private final StringBuilder text = new StringBuilder();
        private final ByteArrayOutputStream binary = new ByteArrayOutputStream();
        private int textBytes;
        private volatile Registration idleTimer = Registration.NOOP;
        private volatile WebSocket socket;

        Listener(WebSocketSession session, WebSocketHandler handler) {
            this.session = session;
            this.handler = handler;
        }

        @Override
        public void onOpen(WebSocket webSocket) {
            this.socket = webSocket;
        }

        /** After {@code connect} attached the socket: notify, start the idle timer, ask for the first message. */
        void opened() {
            if (!safely(() -> handler.onOpen(session))) {
                return;
            }
            touch();
            socket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            touch();
            textBytes += data.toString().getBytes(StandardCharsets.UTF_8).length;
            if (textBytes > maxMessageBytes) {
                tooBig();
                return null;
            }
            text.append(data);
            if (last) {
                String message = text.toString();
                text.setLength(0);
                textBytes = 0;
                if (!safely(() -> handler.onText(session, message))) {
                    return null;
                }
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
            touch();
            if (binary.size() + data.remaining() > maxMessageBytes) {
                tooBig();
                return null;
            }
            byte[] chunk = new byte[data.remaining()];
            data.get(chunk);
            binary.writeBytes(chunk);
            if (last) {
                byte[] message = binary.toByteArray();
                binary.reset();
                if (!safely(() -> handler.onBinary(session, message))) {
                    return null;
                }
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onPing(WebSocket webSocket, ByteBuffer message) {
            touch();
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onPong(WebSocket webSocket, ByteBuffer message) {
            touch();
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            session.finish(new WebSocketSession.CloseStatus(statusCode, reason));
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            report(new TransportException(TransportException.Kind.IO, "WebSocket connection failed ("
                    + error.getClass().getSimpleName() + ")", error, session.id(), ExecutionPhase.READ_BODY,
                    RemoteOutcome.UNKNOWN));
            session.finish(new WebSocketSession.CloseStatus(WebSocketSession.ABNORMAL_CLOSURE,
                    error.getClass().getSimpleName()));
        }

        void finished(WebSocketSession.CloseStatus status) {
            idleTimer.unregister();
            try {
                handler.onClose(session, status.code(), status.reason());
            } catch (RuntimeException ignored) {
                // the session is over; nothing left to report to
            }
        }

        private void touch() {
            if (idleTimeout == null) {
                return;
            }
            idleTimer.unregister();
            idleTimer = DeadlineScheduler.shared().schedule(this::idle, idleTimeout.toNanos());
        }

        private void idle() {
            report(new ReqHelmeTimeoutException(TimeoutKind.STREAM_IDLE, idleTimeout, idleTimeout, session.id(),
                    ExecutionPhase.READ_BODY, RemoteOutcome.UNKNOWN, null));
            closeQuietly(WebSocketSession.NORMAL_CLOSURE, IDLE_REASON);
        }

        private void tooBig() {
            report(new StreamFormatException("WebSocket message larger than " + maxMessageBytes + " bytes", null,
                    session.id()));
            closeQuietly(WebSocketSession.MESSAGE_TOO_BIG, MESSAGE_TOO_BIG_REASON);
        }

        private boolean safely(Runnable call) {
            try {
                call.run();
                return true;
            } catch (RuntimeException e) {
                report(e);
                closeQuietly(WebSocketSession.INTERNAL_ERROR, HANDLER_FAILED_REASON);
                return false;
            }
        }

        private void report(Throwable error) {
            try {
                handler.onError(session, error);
            } catch (RuntimeException ignored) {
                // the handler is already failing
            }
        }

        private void closeQuietly(int code, String reason) {
            try {
                session.close(code, reason);
            } catch (ReqHelmeException | IllegalStateException e) {
                session.abort();
            }
            DeadlineScheduler.shared().schedule(session::abort, sendTimeout.toNanos());
        }
    }

    /** Connector settings. Not thread-safe. */
    public static final class Builder {

        private Duration connectTimeout = Duration.ofSeconds(10);
        private Duration idleTimeout;
        private Duration sendTimeout = Duration.ofSeconds(10);
        private int maxMessageBytes = 1024 * 1024;
        private final List<String> subprotocols = new ArrayList<>();
        private final HttpHeaders headers = new HttpHeaders();
        private final List<HeaderProvider> headerProviders = new ArrayList<>();
        private AuthProvider auth;
        private SSLContext sslContext;

        private Builder() {
        }

        /** Limit for TCP connect plus handshake (default 10 s). */
        public Builder connectTimeout(Duration value) {
            this.connectTimeout = positive(value, "connectTimeout");
            return this;
        }

        /** Closes the session when nothing (message, ping, pong) arrives for this long; off by default. */
        public Builder idleTimeout(Duration value) {
            this.idleTimeout = value == null ? null : positive(value, "idleTimeout");
            return this;
        }

        /** Longest wait for one send (default 10 s); a send that cannot complete drops the connection. */
        public Builder sendTimeout(Duration value) {
            this.sendTimeout = positive(value, "sendTimeout");
            return this;
        }

        /** Largest accepted message after joining fragments (default 1 MiB); larger ones close the session with 1009. */
        public Builder maxMessageBytes(int value) {
            if (value < 1) {
                throw new IllegalArgumentException("maxMessageBytes must be >= 1");
            }
            this.maxMessageBytes = value;
            return this;
        }

        public Builder subprotocol(String value) {
            subprotocols.add(Objects.requireNonNull(value, "subprotocol"));
            return this;
        }

        /** A handshake header; WebSocket protocol headers are managed by the JDK and ignored. */
        public Builder header(String name, String value) {
            headers.set(name, value);
            return this;
        }

        public Builder headerProvider(HeaderProvider provider) {
            headerProviders.add(Objects.requireNonNull(provider, "provider"));
            return this;
        }

        /** Credentials for the handshake, e.g. a token cache; applied only to the URI being connected. */
        public Builder auth(AuthProvider provider) {
            this.auth = provider;
            return this;
        }

        public Builder sslContext(SSLContext context) {
            this.sslContext = context;
            return this;
        }

        public WebSocketConnector build() {
            return new WebSocketConnector(this);
        }

        private static Duration positive(Duration value, String name) {
            Objects.requireNonNull(value, name);
            if (value.isNegative() || value.isZero()) {
                throw new IllegalArgumentException(name + " must be positive");
            }
            return value;
        }
    }
}

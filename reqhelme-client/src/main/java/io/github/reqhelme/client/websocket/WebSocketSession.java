package io.github.reqhelme.client.websocket;

import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import io.github.reqhelme.core.exception.TimeoutKind;
import io.github.reqhelme.core.exception.TransportException;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * An open WebSocket connection. Sends are serialized and each waits at most {@code sendTimeout}.
 * Thread-safe. Closing releases the connection and its HTTP client.
 */
public final class WebSocketSession implements AutoCloseable {

    /** How the session ended. */
    public record CloseStatus(int code, String reason) {
    }

    public static final int NORMAL_CLOSURE = WebSocket.NORMAL_CLOSURE;
    /** Reported (never sent) when the connection ended without a close handshake. */
    public static final int ABNORMAL_CLOSURE = 1006;
    static final int MESSAGE_TOO_BIG = 1009;
    static final int INTERNAL_ERROR = 1011;
    private static final String CLIENT_CLOSING = "client closing";
    private static final String ABORTED = "aborted";

    private final String id;
    private final URI uri;
    private final Duration sendTimeout;
    private final HttpClient httpClient;
    private final ReentrantLock sendLock = new ReentrantLock();
    private final CompletableFuture<CloseStatus> closed = new CompletableFuture<>();
    private volatile WebSocket socket;
    private volatile Consumer<CloseStatus> onFinish = status -> { };

    WebSocketSession(String id, URI uri, Duration sendTimeout, HttpClient httpClient) {
        this.id = id;
        this.uri = uri;
        this.sendTimeout = sendTimeout;
        this.httpClient = httpClient;
    }

    void attach(WebSocket socket) {
        this.socket = socket;
    }

    void onFinish(Consumer<CloseStatus> callback) {
        this.onFinish = callback;
    }

    public String id() {
        return id;
    }

    public URI uri() {
        return uri;
    }

    /** The subprotocol the server selected, or an empty string. */
    public String subprotocol() {
        return socket.getSubprotocol();
    }

    public boolean isOpen() {
        return !closed.isDone() && !socket.isOutputClosed();
    }

    /** Completes when the session has closed, for any reason. */
    public CompletableFuture<CloseStatus> closeFuture() {
        return closed.copy();
    }

    public void sendText(String message) {
        send(() -> socket.sendText(message, true));
    }

    public void sendBinary(byte[] message) {
        send(() -> socket.sendBinary(ByteBuffer.wrap(message.clone()), true));
    }

    public void ping(byte[] payload) {
        send(() -> socket.sendPing(ByteBuffer.wrap(payload.clone())));
    }

    /** Starts a normal close handshake and waits up to {@code sendTimeout} for it to be sent. */
    public void close(int statusCode, String reason) {
        if (closed.isDone() || socket.isOutputClosed()) {
            return;
        }
        try {
            send(() -> socket.sendClose(statusCode, reason));
        } catch (RuntimeException e) {
            abort();
        }
    }

    @Override
    public void close() {
        close(NORMAL_CLOSURE, CLIENT_CLOSING);
    }

    /** Drops the connection without a close handshake. */
    public void abort() {
        WebSocket current = socket;
        if (current != null) {
            current.abort();
        }
        finish(new CloseStatus(ABNORMAL_CLOSURE, ABORTED));
    }

    private void send(Supplier<CompletableFuture<WebSocket>> operation) {
        if (closed.isDone()) {
            throw new IllegalStateException("WebSocket session is closed");
        }
        sendLock.lock();
        try {
            operation.get().get(sendTimeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            abort();
            throw new ReqHelmeTimeoutException(TimeoutKind.TOTAL, sendTimeout, sendTimeout, id,
                    ExecutionPhase.SERIALIZE, RemoteOutcome.UNKNOWN, e);
        } catch (ExecutionException e) {
            throw new TransportException(TransportException.Kind.IO, "WebSocket send failed",
                    e.getCause() == null ? e : e.getCause(), id, ExecutionPhase.SERIALIZE, RemoteOutcome.UNKNOWN);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            abort();
            throw new TransportException(TransportException.Kind.IO, "Interrupted while sending", e, id,
                    ExecutionPhase.SERIALIZE, RemoteOutcome.UNKNOWN);
        } finally {
            sendLock.unlock();
        }
    }

    /** @return {@code true} the first time, so close handling runs once */
    boolean finish(CloseStatus status) {
        if (!closed.complete(status)) {
            return false;
        }
        httpClient.shutdownNow();
        onFinish.accept(status);
        return true;
    }

    @Override
    public String toString() {
        return "WebSocketSession[" + id + ", " + uri.getHost() + (closed.isDone() ? ", closed" : "") + "]";
    }
}

package io.github.reqhelme.client.stream;

import io.github.reqhelme.client.ConvertibleResponse;
import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.core.DeadlineScheduler;
import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.Registration;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ReqHelmeIOException;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import io.github.reqhelme.core.exception.TimeoutKind;
import io.github.reqhelme.core.exception.TransportException;

import java.io.IOException;
import java.time.Duration;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * A response read item by item. The caller owns it: iterate, then close (try-with-resources).
 * Reading is pull-based, so a slow consumer slows the producer through normal TCP flow control;
 * nothing is buffered beyond one item and the read buffer.
 *
 * <p>Limits: the request's total timeout bounds the whole stream; {@link StreamLimits} adds a
 * first-event and an idle limit, enforced by a timer that closes the response, so a blocked read
 * ends. Items already returned stay valid; the failure is thrown from the next read. Streams are
 * never retried or resumed automatically once items have been delivered; for SSE,
 * {@link #lastEventId()} is what a reconnect would send as {@code Last-Event-ID}.
 *
 * <p>One thread reads; {@link #close()} may be called from any thread to stop the stream.
 *
 * @param <T> item type
 */
public final class EventStream<T> implements Iterable<T>, AutoCloseable {

    /** Produces the next item from the line reader, or {@code null} at the end. */
    interface Decoder<T> {
        T next(LineReader reader) throws IOException;
    }

    private final ConvertibleResponse response;
    private final String requestId;
    private final LineReader reader;
    private final Decoder<T> decoder;
    private final StreamLimits limits;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final long openedNanos = System.nanoTime();

    private volatile long lastActivityNanos = openedNanos;
    private volatile boolean anyItem;
    private volatile TimeoutKind expired;
    private volatile Registration timer = Registration.NOOP;
    private volatile String lastEventId;
    private volatile Duration retry;
    private T next;
    private boolean finished;
    private long items;

    EventStream(ClientRequest request, ConvertibleResponse response, StreamLimits limits, Decoder<T> decoder) {
        this.response = response;
        this.requestId = request.requestId();
        this.limits = limits;
        this.decoder = decoder;
        try {
            this.reader = new LineReader(response.body(), limits.maxEventBytes(), this::activity);
        } catch (IOException e) {
            response.close();
            throw failure(e);
        }
        arm(Math.min(limits.firstEvent().toNanos(), limits.idle().toNanos()));
    }

    /** Blocks until the next item is available; {@code false} at the end of the stream or after close. */
    public boolean hasNext() {
        if (next != null) {
            return true;
        }
        if (finished || closed.get()) {
            return false;
        }
        try {
            next = decoder.next(reader);
        } catch (LineReader.LineTooLongException e) {
            close();
            throw new StreamFormatException("Stream item larger than " + limits.maxEventBytes() + " bytes", e,
                    requestId);
        } catch (IOException | RuntimeException e) {
            boolean closedByUs = closed.get() && expired == null;
            close();
            if (closedByUs) {
                return false;
            }
            throw failure(e);
        }
        if (expired != null) {
            // a limit fired while the read was completing: the limit wins
            next = null;
            close();
            throw failure(null);
        }
        if (next == null) {
            finished = true;
            close();
            return false;
        }
        items++;
        anyItem = true;
        return true;
    }

    /** The next item. */
    public T next() {
        if (!hasNext()) {
            throw new NoSuchElementException();
        }
        T item = next;
        next = null;
        return item;
    }

    /** Single-use iterator over the remaining items. */
    @Override
    public Iterator<T> iterator() {
        return new Iterator<>() {
            @Override
            public boolean hasNext() {
                return EventStream.this.hasNext();
            }

            @Override
            public T next() {
                return EventStream.this.next();
            }
        };
    }

    /** The remaining items as a sequential stream; closing it closes this stream. */
    public Stream<T> stream() {
        return StreamSupport.stream(Spliterators.spliteratorUnknownSize(iterator(), Spliterator.ORDERED), false)
                .onClose(this::close);
    }

    /** Items delivered so far. */
    public long itemCount() {
        return items;
    }

    /** Last SSE event id seen, for {@code Last-Event-ID} when reconnecting; {@code null} for other formats. */
    public String lastEventId() {
        return lastEventId;
    }

    /** Last SSE {@code retry} hint, or {@code null}. */
    public Duration retry() {
        return retry;
    }

    /** Stops reading and releases the connection. Idempotent; safe from any thread. */
    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            timer.unregister();
            response.close();
        }
    }

    void sseState(String id, Duration retryHint) {
        if (id != null) {
            lastEventId = id;
        }
        if (retryHint != null) {
            retry = retryHint;
        }
    }

    /** Every line read counts as activity, including SSE comments used as keep-alives. */
    private void activity() {
        lastActivityNanos = System.nanoTime();
    }

    private void arm(long delayNanos) {
        timer = DeadlineScheduler.shared().schedule(this::check, delayNanos);
    }

    private void check() {
        if (closed.get()) {
            return;
        }
        long now = System.nanoTime();
        if (!anyItem) {
            long left = openedNanos + limits.firstEvent().toNanos() - now;
            if (left <= 0) {
                expire(TimeoutKind.STREAM_FIRST_EVENT);
                return;
            }
            arm(Math.min(left, limits.idle().toNanos()));
            return;
        }
        long left = lastActivityNanos + limits.idle().toNanos() - now;
        if (left <= 0) {
            expire(TimeoutKind.STREAM_IDLE);
        } else {
            arm(left);
        }
    }

    private void expire(TimeoutKind kind) {
        expired = kind;
        // closing may block briefly inside the transport; keep the shared timer thread free
        Thread.ofVirtual().start(this::close);
    }

    private RuntimeException failure(Exception e) {
        TimeoutKind kind = expired;
        if (kind != null) {
            Duration limit = kind == TimeoutKind.STREAM_FIRST_EVENT ? limits.firstEvent() : limits.idle();
            return new ReqHelmeTimeoutException(kind, limit, Duration.ofNanos(System.nanoTime() - openedNanos),
                    requestId, ExecutionPhase.READ_BODY, RemoteOutcome.UNKNOWN, e);
        }
        if (e instanceof ReqHelmeIOException wrapped) {
            return wrapped.getFailure();
        }
        if (e instanceof RuntimeException runtime) {
            return runtime;
        }
        return new TransportException(TransportException.Kind.IO, "stream read failed after " + items + " items", e,
                requestId, ExecutionPhase.READ_BODY, RemoteOutcome.UNKNOWN);
    }
}

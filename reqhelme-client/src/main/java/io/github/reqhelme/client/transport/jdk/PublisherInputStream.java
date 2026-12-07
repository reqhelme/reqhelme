package io.github.reqhelme.client.transport.jdk;

import io.github.reqhelme.core.CancellationReason;
import io.github.reqhelme.client.error.ResponseTooLargeException;
import io.github.reqhelme.core.ExecutionContext;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ReqHelmeException;
import io.github.reqhelme.core.exception.ReqHelmeIOException;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import io.github.reqhelme.core.exception.TimeoutKind;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Flow;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Blocking {@link InputStream} over the JDK body publisher with one-item demand (bounded memory).
 *
 * <p>Every wait is bounded by {@code min(remaining deadline, read inactivity)}, so slow "trickle"
 * responses that keep the connection alive still hit the total deadline. Cancellation of the
 * execution context aborts a blocked reader immediately.
 */
final class PublisherInputStream extends InputStream implements Flow.Subscriber<List<ByteBuffer>> {

    private static final Object COMPLETE = new Object();
    private static final Object ABORTED = new Object();
    private static final Object CLOSED = new Object();

    private record Failure(Throwable error) {
    }

    private final LinkedBlockingQueue<Object> queue = new LinkedBlockingQueue<>();
    private final ExecutionContext context;
    private final long inactivityNanos;
    private final long maxBytes;
    private long received;
    private final AtomicReference<Flow.Subscription> subscription = new AtomicReference<>();
    private final AtomicBoolean closed = new AtomicBoolean();

    private Iterator<ByteBuffer> buffers = Collections.emptyIterator();
    private ByteBuffer current;
    private boolean finished;

    PublisherInputStream(ExecutionContext context, Duration readInactivityTimeout, long maxBytes) {
        this.context = context;
        this.inactivityNanos = readInactivityTimeout == null ? Long.MAX_VALUE : readInactivityTimeout.toNanos();
        this.maxBytes = maxBytes;
    }

    @Override
    public void onSubscribe(Flow.Subscription s) {
        if (!subscription.compareAndSet(null, s)) {
            s.cancel();
            return;
        }
        if (closed.get()) {
            s.cancel();
        } else {
            s.request(1);
        }
    }

    @Override
    public void onNext(List<ByteBuffer> item) {
        queue.offer(item);
    }

    @Override
    public void onError(Throwable throwable) {
        queue.offer(new Failure(throwable));
    }

    @Override
    public void onComplete() {
        queue.offer(COMPLETE);
    }

    /** Aborts a blocked or future read (cancellation hook; non-blocking). */
    void abort() {
        queue.offer(ABORTED);
        cancelSubscription();
    }

    @Override
    public int read() throws IOException {
        byte[] one = new byte[1];
        int n = read(one, 0, 1);
        return n == -1 ? -1 : one[0] & 0xFF;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        Objects.checkFromIndexSize(off, len, b.length);
        if (closed.get()) {
            throw new IOException("Response body stream is closed");
        }
        if (len == 0) {
            return 0;
        }
        if (!ensureData()) {
            return -1;
        }
        int n = Math.min(len, current.remaining());
        current.get(b, off, n);
        return n;
    }

    @Override
    public int available() {
        return current == null ? 0 : current.remaining();
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            cancelSubscription();
            queue.clear();
            // wakes a reader blocked in another thread (stream timeouts close from a timer)
            queue.offer(CLOSED);
        }
    }

    @SuppressWarnings("unchecked")
    private boolean ensureData() throws IOException {
        while (current == null || !current.hasRemaining()) {
            if (buffers.hasNext()) {
                current = buffers.next();
                continue;
            }
            if (finished) {
                return false;
            }
            Object item = next();
            if (item instanceof List<?> list) {
                if (maxBytes > 0) {
                    for (ByteBuffer buffer : (List<ByteBuffer>) list) {
                        received += buffer.remaining();
                    }
                    if (received > maxBytes) {
                        cancelSubscription();
                        finished = true;
                        throw new ReqHelmeIOException(new ResponseTooLargeException(maxBytes, context.requestId()));
                    }
                }
                buffers = ((List<ByteBuffer>) list).iterator();
                current = null;
                Flow.Subscription s = subscription.get();
                if (s != null) {
                    s.request(1);
                }
            } else if (item == COMPLETE) {
                finished = true;
                return false;
            } else if (item == CLOSED) {
                queue.offer(CLOSED);
                throw new IOException("Response body stream is closed");
            } else if (item == ABORTED) {
                queue.offer(ABORTED); // keep sticky for subsequent reads
                throw new ReqHelmeIOException(abortFailure());
            } else if (item instanceof Failure failure) {
                finished = true;
                if (context.cancellation().isCancelled()) {
                    throw new ReqHelmeIOException(context.failureFor(failure.error()));
                }
                if (failure.error() instanceof IOException io) {
                    throw io;
                }
                throw new IOException("Response body failed", failure.error());
            }
        }
        return true;
    }

    private Object next() throws IOException {
        long wait = Math.min(context.deadline().remainingNanos(), inactivityNanos);
        Object item;
        try {
            item = wait <= 0 ? queue.poll() : queue.poll(wait, TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            context.cancellation().cancel(CancellationReason.INTERRUPTED);
            cancelSubscription();
            throw new ReqHelmeIOException(context.failureFor(e));
        }
        if (item != null) {
            return item;
        }
        cancelSubscription();
        if (context.deadline().isExpired()) {
            context.cancellation().cancel(CancellationReason.DEADLINE);
            throw new ReqHelmeIOException(context.failureFor(null));
        }
        throw new ReqHelmeIOException(new ReqHelmeTimeoutException(TimeoutKind.READ_INACTIVITY,
                Duration.ofNanos(inactivityNanos), context.elapsed(), context.requestId(), context.phase(),
                RemoteOutcome.UNKNOWN, null));
    }

    private ReqHelmeException abortFailure() {
        return context.cancellation().isCancelled()
                ? context.failureFor(null)
                : new ReqHelmeException("Response body stream aborted");
    }

    private void cancelSubscription() {
        Flow.Subscription s = subscription.get();
        if (s != null) {
            s.cancel();
        }
    }
}

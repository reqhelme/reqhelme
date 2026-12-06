package io.github.reqhelme.client.transport.jdk;

import io.github.reqhelme.client.http.StreamingBody;
import io.github.reqhelme.core.ExecutionContext;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Bounded pipe (16 x 8 KiB) connecting a {@link StreamingBody} writer, running on its own virtual
 * thread, to the JDK body publisher's {@link InputStream}. A writer failure is delivered to the
 * reader as an error — never as a silently truncated body. Cancellation aborts both sides.
 */
final class StreamingBodyPipe {

    private static final int CHUNK_SIZE = 8 * 1024;
    private static final long POLL_MILLIS = 50;
    private static final Object EOF = new Object();

    private record Failure(Throwable error) {
    }

    private final ArrayBlockingQueue<Object> queue = new ArrayBlockingQueue<>(16);
    private volatile boolean aborted;

    private StreamingBodyPipe() {
    }

    /** Starts the writer and returns the stream the transport reads from. */
    static InputStream start(StreamingBody writer, ExecutionContext context) {
        StreamingBodyPipe pipe = new StreamingBodyPipe();
        context.cancellation().onCancel(pipe::abort);
        Sink sink = pipe.new Sink();
        Thread.ofVirtual().name("reqhelme-body-writer-" + context.requestId()).start(() -> {
            try {
                writer.writeTo(sink);
                sink.close();
            } catch (Throwable t) {
                pipe.fail(t);
            }
        });
        return pipe.new Source();
    }

    void abort() {
        aborted = true;
    }

    private void fail(Throwable error) {
        try {
            put(new Failure(error));
        } catch (IOException ignored) {
            // reader already gone
        }
    }

    private void put(Object item) throws IOException {
        try {
            while (!aborted) {
                if (queue.offer(item, POLL_MILLIS, TimeUnit.MILLISECONDS)) {
                    return;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        throw new IOException("Request body stream aborted");
    }

    private final class Sink extends OutputStream {
        private byte[] buffer = new byte[CHUNK_SIZE];
        private int count;
        private boolean closed;

        @Override
        public void write(int b) throws IOException {
            ensureOpen();
            if (count == buffer.length) {
                flushChunk();
            }
            buffer[count++] = (byte) b;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            ensureOpen();
            java.util.Objects.checkFromIndexSize(off, len, b.length);
            while (len > 0) {
                if (count == buffer.length) {
                    flushChunk();
                }
                int n = Math.min(len, buffer.length - count);
                System.arraycopy(b, off, buffer, count, n);
                count += n;
                off += n;
                len -= n;
            }
        }

        @Override
        public void flush() throws IOException {
            ensureOpen();
            flushChunk();
        }

        @Override
        public void close() throws IOException {
            if (closed) {
                return;
            }
            flushChunk();
            closed = true;
            put(EOF);
        }

        private void flushChunk() throws IOException {
            if (count > 0) {
                put(Arrays.copyOf(buffer, count));
                buffer = new byte[CHUNK_SIZE];
                count = 0;
            }
        }

        private void ensureOpen() throws IOException {
            if (closed) {
                throw new IOException("Stream closed");
            }
            if (aborted) {
                throw new IOException("Request body stream aborted");
            }
        }
    }

    private final class Source extends InputStream {
        private byte[] current;
        private int position;
        private boolean eof;

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n == -1 ? -1 : one[0] & 0xFF;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            java.util.Objects.checkFromIndexSize(off, len, b.length);
            if (len == 0) {
                return 0;
            }
            while (current == null || position == current.length) {
                if (eof) {
                    return -1;
                }
                Object item = take();
                if (item == EOF) {
                    eof = true;
                    return -1;
                }
                if (item instanceof Failure failure) {
                    aborted = true;
                    throw new IOException("Streaming request body writer failed", failure.error());
                }
                current = (byte[]) item;
                position = 0;
            }
            int n = Math.min(len, current.length - position);
            System.arraycopy(current, position, b, off, n);
            position += n;
            return n;
        }

        @Override
        public void close() {
            aborted = true;
            queue.clear();
        }

        private Object take() throws IOException {
            try {
                while (true) {
                    if (aborted) {
                        throw new IOException("Request body stream aborted");
                    }
                    Object item = queue.poll(POLL_MILLIS, TimeUnit.MILLISECONDS);
                    if (item != null) {
                        return item;
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while reading request body", e);
            }
        }
    }
}

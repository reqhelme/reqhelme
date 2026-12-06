package io.github.reqhelme.client.http;

import java.nio.file.Path;
import java.util.Objects;

/**
 * Serialized request body as handed to interceptors and the transport. Bodies declare whether they
 * are repeatable; non-repeatable bodies are never replayed.
 */
public sealed interface RequestBody permits RequestBody.Empty, RequestBody.Bytes, RequestBody.File,
        RequestBody.Streaming {

    /** Byte length, or {@code -1} when unknown. */
    long contentLength();

    /** Whether the body can be sent more than once (retries, auth replay, redirects). */
    boolean repeatable();

    static RequestBody empty() {
        return Empty.INSTANCE;
    }

    /** Wraps bytes without copying; callers must not mutate the array afterwards. */
    static RequestBody ofBytes(byte[] bytes) {
        return new Bytes(bytes);
    }

    static RequestBody ofFile(Path path) {
        return new File(path);
    }

    static RequestBody ofStream(StreamingBody writer, long contentLength) {
        return new Streaming(writer, contentLength);
    }

    /** No body. */
    enum Empty implements RequestBody {
        INSTANCE;

        @Override
        public long contentLength() {
            return 0;
        }

        @Override
        public boolean repeatable() {
            return true;
        }
    }

    /** In-memory body. */
    record Bytes(byte[] bytes) implements RequestBody {
        public Bytes {
            Objects.requireNonNull(bytes, "bytes");
        }

        @Override
        public long contentLength() {
            return bytes.length;
        }

        @Override
        public boolean repeatable() {
            return true;
        }
    }

    /** File body, streamed from disk by the transport. Length is determined at send time. */
    record File(Path path) implements RequestBody {
        public File {
            Objects.requireNonNull(path, "path");
        }

        @Override
        public long contentLength() {
            return -1;
        }

        @Override
        public boolean repeatable() {
            return true;
        }
    }

    /** Streaming body written on demand; non-repeatable. */
    record Streaming(StreamingBody writer, long contentLength) implements RequestBody {
        public Streaming {
            Objects.requireNonNull(writer, "writer");
            if (contentLength < -1) {
                throw new IllegalArgumentException("contentLength must be >= -1");
            }
        }

        @Override
        public boolean repeatable() {
            return false;
        }
    }
}

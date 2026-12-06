package io.github.reqhelme.core.exception;

import java.io.IOException;

/**
 * Checked carrier used inside I/O code paths (e.g. {@code InputStream.read}) to transport a
 * normalized failure through third-party code (converters, user callbacks) that only expects
 * {@link IOException}. The executor unwraps it to the original {@link ReqHelmeException}.
 */
public class ReqHelmeIOException extends IOException {

    public ReqHelmeIOException(ReqHelmeException failure) {
        super(failure.getMessage(), failure);
    }

    public ReqHelmeException getFailure() {
        return (ReqHelmeException) getCause();
    }
}

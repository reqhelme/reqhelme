package io.reqhelme.client.internal;

import io.reqhelme.client.http.ClientResponse;
import io.reqhelme.client.http.HttpHeaders;
import io.reqhelme.client.http.HttpStatus;
import io.reqhelme.core.ConcurrencyLimiter;
import io.reqhelme.core.ExecutionContext;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;

/** Response owned by the caller (exchange without auto-close): closing it ends the request. */
final class HandedOverResponse implements ClientResponse {

    private final ClientResponse delegate;
    private final ConcurrencyLimiter.Permit permit;
    private final ExecutionContext context;
    private final AtomicBoolean closed = new AtomicBoolean();

    HandedOverResponse(ClientResponse delegate, ConcurrencyLimiter.Permit permit, ExecutionContext context) {
        this.delegate = delegate;
        this.permit = permit;
        this.context = context;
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
        finish(null);
    }

    void fail(Throwable failure) {
        finish(failure);
    }

    private void finish(Throwable failure) {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        try {
            delegate.close();
        } finally {
            if (permit != null) {
                permit.close();
            }
            context.complete(failure);
        }
    }
}

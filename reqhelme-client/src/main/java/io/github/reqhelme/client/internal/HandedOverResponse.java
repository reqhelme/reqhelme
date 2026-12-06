package io.github.reqhelme.client.internal;

import io.github.reqhelme.client.http.ClientResponse;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpStatus;
import io.github.reqhelme.core.ExecutionContext;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** Response owned by the caller (exchange without auto-close): closing it ends the request. */
final class HandedOverResponse implements ClientResponse {

    private final ClientResponse delegate;
    private final AdmissionPermits permit;
    private final ExecutionContext context;
    private final Consumer<Throwable> onFinish;
    private final AtomicBoolean closed = new AtomicBoolean();

    HandedOverResponse(ClientResponse delegate, AdmissionPermits permit, ExecutionContext context,
                       Consumer<Throwable> onFinish) {
        this.delegate = delegate;
        this.permit = permit;
        this.context = context;
        this.onFinish = onFinish;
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
            onFinish.accept(failure);
        }
    }
}

package io.github.reqhelme.client.internal;

import io.github.reqhelme.core.ExecutionContext;
import io.github.reqhelme.core.exception.ReqHelmeCancelledException;
import io.github.reqhelme.core.exception.ReqHelmeException;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import io.github.reqhelme.core.exception.TransportException;

import java.io.IOException;
import java.io.UncheckedIOException;

final class Failures {

    private Failures() {
    }

    /**
     * Normalizes a failure. Once the context is cancelled or expired, the cancellation outcome wins
     * over whatever secondary exception the aborted work produced.
     */
    static RuntimeException translate(Throwable failure, ExecutionContext context) {
        if (failure instanceof Error error) {
            throw error;
        }
        ReqHelmeException normalized = find(failure);
        if (context.cancellation().isCancelled() || context.deadline().isExpired()) {
            if (normalized instanceof ReqHelmeTimeoutException || normalized instanceof ReqHelmeCancelledException) {
                return normalized;
            }
            return context.failureFor(failure);
        }
        if (normalized != null) {
            return normalized;
        }
        Throwable io = failure instanceof UncheckedIOException unchecked ? unchecked.getCause() : failure;
        if (io instanceof IOException) {
            return new TransportException(TransportException.Kind.IO, String.valueOf(io.getMessage()), io,
                    context.requestId(), context.phase(), context.remoteOutcomeNow());
        }
        if (failure instanceof RuntimeException runtime) {
            return runtime;
        }
        return new ReqHelmeException("Request failed", failure, context.requestId(), context.phase(),
                context.remoteOutcomeNow());
    }

    private static ReqHelmeException find(Throwable failure) {
        Throwable current = failure;
        for (int depth = 0; current != null && depth < 10; depth++) {
            if (current instanceof ReqHelmeException reqHelmeException) {
                return reqHelmeException;
            }
            current = current.getCause();
        }
        return null;
    }
}

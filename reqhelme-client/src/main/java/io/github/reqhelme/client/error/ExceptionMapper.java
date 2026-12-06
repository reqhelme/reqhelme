package io.github.reqhelme.client.error;

/**
 * Maps a request failure to the exception the caller should see. Mappers can only change which
 * exception is thrown; they cannot turn a failure into a successful result (that is what
 * fallbacks are for). Returning {@code null} keeps the original exception.
 */
@FunctionalInterface
public interface ExceptionMapper<E extends Throwable> {

    RuntimeException map(E exception, RequestContext context);
}

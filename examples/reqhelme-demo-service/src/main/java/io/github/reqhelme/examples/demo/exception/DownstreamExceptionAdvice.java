package io.github.reqhelme.examples.demo.exception;

import io.github.reqhelme.client.error.HttpClientErrorException;
import io.github.reqhelme.client.error.HttpServerErrorException;
import io.github.reqhelme.client.error.ReqHelmeAdvice;
import io.github.reqhelme.client.error.ReqHelmeExceptionHandler;
import io.github.reqhelme.client.error.RequestContext;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import org.springframework.stereotype.Component;

/**
 * Global mapping of request failures to application exceptions, discovered automatically by the
 * starter. Client-, host- and request-level handlers take precedence over these.
 */
@Component
@ReqHelmeAdvice
public class DownstreamExceptionAdvice {

    private static final int NOT_FOUND = 404;

    @ReqHelmeExceptionHandler
    public RuntimeException onClientError(HttpClientErrorException e, RequestContext context) {
        if (e.getStatus().value() == NOT_FOUND) {
            return new CustomerNotFoundException("Not found: " + context.uriTemplate(), e);
        }
        return e;
    }

    @ReqHelmeExceptionHandler
    public RuntimeException onServerError(HttpServerErrorException e) {
        return new DownstreamUnavailableException("Downstream failed with " + e.getStatus().value(), e);
    }

    @ReqHelmeExceptionHandler
    public RuntimeException onTimeout(ReqHelmeTimeoutException e) {
        return new DownstreamUnavailableException("Downstream timed out (" + e.getKind() + ")", e);
    }
}

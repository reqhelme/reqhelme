package io.github.reqhelme.examples.demo.exception;

import io.github.reqhelme.core.exception.ReqHelmeException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Turns the application exceptions into HTTP answers of the demo service itself. */
@RestControllerAdvice
public class ApiErrorHandler {

    @ExceptionHandler(CustomerNotFoundException.class)
    public ProblemDetail notFound(CustomerNotFoundException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(DownstreamUnavailableException.class)
    public ProblemDetail unavailable(DownstreamUnavailableException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }

    /** Anything ReqHelme reports that no handler mapped; its message never contains secrets. */
    @ExceptionHandler(ReqHelmeException.class)
    public ProblemDetail other(ReqHelmeException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, e.getMessage());
        problem.setProperty("remoteOutcome", String.valueOf(e.getRemoteOutcome()));
        problem.setProperty("requestId", e.getRequestId());
        return problem;
    }
}

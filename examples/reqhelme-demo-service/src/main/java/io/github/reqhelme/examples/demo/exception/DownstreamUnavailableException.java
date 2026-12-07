package io.github.reqhelme.examples.demo.exception;

/** The downstream service cannot be used right now (timeout, open circuit, 5xx). */
public class DownstreamUnavailableException extends RuntimeException {

    public DownstreamUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}

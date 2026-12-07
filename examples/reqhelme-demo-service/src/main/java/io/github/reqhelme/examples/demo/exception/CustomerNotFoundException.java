package io.github.reqhelme.examples.demo.exception;

/** Business exception the application works with instead of HTTP details. */
public class CustomerNotFoundException extends RuntimeException {

    public CustomerNotFoundException(String message, Throwable cause) {
        super(message, cause);
    }
}

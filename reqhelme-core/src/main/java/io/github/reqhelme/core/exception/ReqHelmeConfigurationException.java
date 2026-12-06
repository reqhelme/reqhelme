package io.github.reqhelme.core.exception;

/** Invalid or incompatible configuration, detected as early as possible (build time or request validation). */
public class ReqHelmeConfigurationException extends ReqHelmeException {

    public ReqHelmeConfigurationException(String message) {
        super(message);
    }

    public ReqHelmeConfigurationException(String message, Throwable cause) {
        super(message, cause);
    }
}

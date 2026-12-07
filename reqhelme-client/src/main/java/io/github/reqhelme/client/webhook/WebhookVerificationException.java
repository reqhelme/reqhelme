package io.github.reqhelme.client.webhook;

/**
 * A webhook failed verification. Respond with {@code 401} (signature problems) or {@code 400}
 * (malformed or too large) and do not process it. The message never contains the body, secrets or
 * signatures.
 */
public class WebhookVerificationException extends RuntimeException {

    /** Why verification failed. */
    public enum Reason {
        MISSING_SIGNATURE,
        INVALID_SIGNATURE,
        MISSING_TIMESTAMP,
        INVALID_TIMESTAMP,
        STALE_TIMESTAMP,
        MISSING_ID,
        REPLAYED,
        TOO_LARGE
    }

    private final Reason reason;

    public WebhookVerificationException(Reason reason) {
        super("Webhook rejected: " + reason);
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }
}

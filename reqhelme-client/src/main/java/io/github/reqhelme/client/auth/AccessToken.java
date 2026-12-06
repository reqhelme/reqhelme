package io.github.reqhelme.client.auth;

import java.time.Duration;
import java.util.Objects;

/**
 * A token as issued by a token endpoint. Lifetime is relative to when the token was received; it is
 * {@code null} when the endpoint did not say and no fixed lifetime was configured. Such tokens are
 * used until the server rejects them, and no expiry is guessed.
 *
 * @param value        the token; never printed
 * @param lifetime     validity from receipt, or {@code null} if unknown
 * @param refreshToken refresh token if the endpoint issued one, or {@code null}; never printed
 */
public record AccessToken(String value, Duration lifetime, String refreshToken) {

    public AccessToken {
        Objects.requireNonNull(value, "value");
        if (value.isBlank()) {
            throw new IllegalArgumentException("Token must not be blank");
        }
        if (lifetime != null && lifetime.isNegative()) {
            throw new IllegalArgumentException("lifetime must not be negative");
        }
    }

    public static AccessToken of(String value, Duration lifetime) {
        return new AccessToken(value, lifetime, null);
    }

    @Override
    public String toString() {
        return "AccessToken[lifetime=" + lifetime + ", refreshable=" + (refreshToken != null) + "]";
    }
}

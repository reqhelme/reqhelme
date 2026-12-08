package io.github.reqhelme.client.auth;

import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.client.http.HttpStatus;

/**
 * Adds credentials to outgoing requests. Called once per physical attempt, after interceptors and
 * just before sending, so a refreshed token is used on retries.
 *
 * <p>Shared by all requests of a client: implementations must be thread-safe. {@link #apply} may
 * block (e.g. to obtain a token) but must respect {@code context.deadline()}. Failures to obtain
 * credentials should be reported as {@link AuthenticationException}; the request is then not sent.
 * Credentials must never appear in exception messages or {@code toString()}.
 */
public interface AuthProvider {

    void apply(ClientRequest.Builder request, AuthContext context);

    /**
     * The server rejected the credentials of a request from this provider (a status for which
     * {@link #isRejection} is {@code true}). Return {@code true} to replay the request once with
     * fresh credentials (only repeatable bodies, within the deadline). The default does not replay.
     */
    default boolean onUnauthorized(ClientRequest rejected, AuthContext context) {
        return false;
    }

    /** Whether a response status means the credentials were rejected. The default is {@code 401}. */
    default boolean isRejection(int status) {
        return status == HttpStatus.UNAUTHORIZED.value();
    }
}

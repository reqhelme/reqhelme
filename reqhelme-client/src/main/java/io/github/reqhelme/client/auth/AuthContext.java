package io.github.reqhelme.client.auth;

import io.github.reqhelme.core.Deadline;

import java.net.URI;

/** What an {@link AuthProvider} may know about the request it authenticates. */
public interface AuthContext {

    String requestId();

    /** The request's total deadline; credential acquisition must not wait beyond it. */
    Deadline deadline();

    URI uri();
}

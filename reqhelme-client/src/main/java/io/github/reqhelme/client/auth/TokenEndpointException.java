package io.github.reqhelme.client.auth;

import java.io.IOException;

/** The token endpoint answered with an error status. The response body is never included. */
public class TokenEndpointException extends IOException {

    private final int status;

    public TokenEndpointException(int status) {
        super("Token endpoint returned HTTP " + status);
        this.status = status;
    }

    public int getStatus() {
        return status;
    }
}

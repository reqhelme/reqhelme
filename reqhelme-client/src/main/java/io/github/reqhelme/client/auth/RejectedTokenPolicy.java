package io.github.reqhelme.client.auth;

/**
 * What a token cache does when the server rejects a cached token (by default with {@code 401};
 * see {@link TokenCacheOptions#rejectionStatuses(int...)}).
 */
public enum RejectedTokenPolicy {

    /**
     * Drop the rejected token, obtain a new one and replay the request once (only requests whose
     * body can be sent again, and only within the deadline). The default.
     */
    REFRESH_AND_RETRY,

    /**
     * Drop the rejected token and obtain a new one in the background. The current request fails
     * with the server's error; the next request uses the new token.
     */
    REFRESH,

    /** Keep the cached token and fail the request with the server's error. */
    FAIL
}

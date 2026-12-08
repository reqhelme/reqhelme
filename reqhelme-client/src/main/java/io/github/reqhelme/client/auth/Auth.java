package io.github.reqhelme.client.auth;

import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.core.MonotonicClock;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Built-in {@link AuthProvider}s. None of them print their secrets.
 *
 * <pre>{@code
 * ReqHelmeClient client = ReqHelmeClient.builder()
 *     .baseUrl("https://api.example.com")
 *     .auth(Auth.tokens(OAuth2ClientCredentials.builder(tokenUri)
 *             .clientId("svc").clientSecret(secret).scope("payments").build()))
 *     .build();
 * }</pre>
 */
public final class Auth {

    /** Authorization scheme prefix for bearer tokens (RFC 6750). */
    public static final String BEARER_PREFIX = "Bearer ";

    /** Authorization scheme prefix for HTTP Basic (RFC 7617). */
    public static final String BASIC_PREFIX = "Basic ";

    private Auth() {
    }

    /** Static bearer token. */
    public static AuthProvider bearer(String token) {
        Objects.requireNonNull(token, "token");
        String value = BEARER_PREFIX + token;
        validate(value);
        return new Named("bearer", (request, context) -> request.headers().set(HttpHeaders.AUTHORIZATION, value));
    }

    /** Bearer token read for every attempt, e.g. from a rotating secret store. Must be fast. */
    public static AuthProvider bearer(Supplier<String> token) {
        Objects.requireNonNull(token, "token");
        return new Named("bearer", (request, context) -> {
            String value = BEARER_PREFIX + Objects.requireNonNull(token.get(), "token supplier returned null");
            validate(value);
            request.headers().set(HttpHeaders.AUTHORIZATION, value);
        });
    }

    /** HTTP Basic. The password array is not retained. */
    public static AuthProvider basic(String username, char[] password) {
        Objects.requireNonNull(username, "username");
        Objects.requireNonNull(password, "password");
        if (username.indexOf(':') >= 0) {
            throw new IllegalArgumentException("Basic auth usernames must not contain ':'");
        }
        CharBuffer chars = CharBuffer.allocate(username.length() + 1 + password.length);
        chars.put(username).put(':').put(password).flip();
        ByteBuffer bytes = StandardCharsets.UTF_8.encode(chars);
        byte[] raw = new byte[bytes.remaining()];
        bytes.get(raw);
        String value = BASIC_PREFIX + Base64.getEncoder().encodeToString(raw);
        Arrays.fill(raw, (byte) 0);
        Arrays.fill(chars.array(), '\0');
        return new Named("basic", (request, context) -> request.headers().set(HttpHeaders.AUTHORIZATION, value));
    }

    /** API key in a header, e.g. {@code apiKey("X-Api-Key", key)}. */
    public static AuthProvider apiKey(String headerName, String key) {
        if (!HttpHeaders.isToken(headerName)) {
            throw new IllegalArgumentException("Invalid header name: " + headerName);
        }
        Objects.requireNonNull(key, "key");
        validate(key);
        return new Named("api-key", (request, context) -> request.headers().set(headerName, key));
    }

    /** Cached tokens from a {@link TokenSource} with default {@link TokenCacheOptions}. */
    public static TokenCache tokens(TokenSource source) {
        return tokens(source, TokenCacheOptions.defaults());
    }

    public static TokenCache tokens(TokenSource source, TokenCacheOptions options) {
        return new TokenCache(source, options, MonotonicClock.system());
    }

    /**
     * Like {@link #tokens(TokenSource)}, but instances that use the same {@code store} and
     * {@code key} share one access token: a valid stored token is used instead of calling the token
     * endpoint, and newly fetched tokens are stored for the others. Use one key per credential
     * identity (token endpoint, client, scopes, audience); never put secrets in the key.
     *
     * <p>Instances fetching at the same moment may each get a token; the store then keeps the
     * latest. A token rejected with 401 is removed from the store as well.
     */
    public static TokenCache sharedTokens(TokenSource source, SharedTokenStore store, String key) {
        return sharedTokens(source, store, key, TokenCacheOptions.defaults());
    }

    public static TokenCache sharedTokens(TokenSource source, SharedTokenStore store, String key,
                                          TokenCacheOptions options) {
        return sharedTokens(source, store, key, options, MonotonicClock.system(), Clock.systemUTC());
    }

    /** For tests: controllable monotonic and wall clocks. */
    public static TokenCache sharedTokens(TokenSource source, SharedTokenStore store, String key,
                                          TokenCacheOptions options, MonotonicClock clock, Clock wallClock) {
        Duration minRemaining = options.refreshBefore().multipliedBy(2);
        return new TokenCache(new SharedTokenSource(source, store, key, minRemaining, wallClock), options, clock);
    }

    /** For tests: a cache driven by a controllable clock. */
    public static TokenCache tokens(TokenSource source, TokenCacheOptions options, MonotonicClock clock) {
        return new TokenCache(source, options, clock);
    }

    private static void validate(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\r' || c == '\n' || c == '\0') {
                throw new IllegalArgumentException("Credential contains a forbidden control character");
            }
        }
    }

    private record Named(String kind, AuthProvider delegate) implements AuthProvider {
        @Override
        public void apply(ClientRequest.Builder request, AuthContext context) {
            delegate.apply(request, context);
        }

        @Override
        public boolean onUnauthorized(ClientRequest rejected, AuthContext context) {
            return delegate.onUnauthorized(rejected, context);
        }

        @Override
        public boolean isRejection(int status) {
            return delegate.isRejection(status);
        }

        @Override
        public String toString() {
            return "Auth[" + kind + "]";
        }
    }
}

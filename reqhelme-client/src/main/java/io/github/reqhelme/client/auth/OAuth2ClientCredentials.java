package io.github.reqhelme.client.auth;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.convert.FormData;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.MediaType;
import io.github.reqhelme.core.Deadline;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * OAuth 2.0 client credentials grant (RFC 6749 §4.4). Wrap with {@link Auth#tokens} for caching
 * and refresh. Client-credentials tokens are re-acquired rather than refreshed.
 *
 * <pre>{@code
 * TokenSource source = OAuth2ClientCredentials.builder(URI.create("https://idp.example.com/oauth2/token"))
 *     .clientId("orders-service")
 *     .clientSecret(() -> secrets.get("orders-client-secret"))
 *     .scope("payments.read", "payments.write")
 *     .build();
 * }</pre>
 */
public final class OAuth2ClientCredentials implements TokenSource {

    /** How the client authenticates at the token endpoint. */
    public enum ClientAuthentication {
        /** {@code Authorization: Basic} header (recommended by RFC 6749). */
        BASIC_HEADER,
        /** {@code client_id} and {@code client_secret} form fields. */
        REQUEST_BODY
    }

    private final URI tokenUri;
    private final String clientId;
    private final Supplier<String> clientSecret;
    private final List<String> scopes;
    private final String audience;
    private final ClientAuthentication authentication;
    private final ReqHelmeClient client;

    private OAuth2ClientCredentials(Builder builder) {
        this.tokenUri = builder.tokenUri;
        this.clientId = Objects.requireNonNull(builder.clientId, "clientId");
        this.clientSecret = Objects.requireNonNull(builder.clientSecret, "clientSecret");
        this.scopes = List.copyOf(builder.scopes);
        this.audience = builder.audience;
        this.authentication = builder.authentication;
        this.client = builder.client != null ? builder.client : TokenRequests.defaultClient();
    }

    public static Builder builder(URI tokenUri) {
        return new Builder(tokenUri);
    }

    @Override
    public AccessToken fetch(Deadline deadline) throws IOException {
        FormData form = FormData.of("grant_type", "client_credentials");
        if (!scopes.isEmpty()) {
            form.add("scope", String.join(" ", scopes));
        }
        if (audience != null) {
            form.add("audience", audience);
        }
        ReqHelmeClient.RequestBodySpec spec = client.post().uri(tokenUri)
                .timeout(TokenRequests.remaining(deadline))
                .accept(MediaType.APPLICATION_JSON);
        String secret = clientSecret.get();
        if (authentication == ClientAuthentication.BASIC_HEADER) {
            String credentials = urlEncode(clientId) + ":" + urlEncode(secret);
            spec.header(HttpHeaders.AUTHORIZATION,
                    "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8)));
        } else {
            form.add("client_id", clientId).add("client_secret", secret);
        }
        Map<?, ?> json = TokenRequests.readJson(spec.body(form));
        String token = TokenRequests.requiredString(json, "access_token");
        Double expiresIn = TokenRequests.optionalNumber(json, "expires_in");
        return new AccessToken(token, expiresIn == null ? null : Duration.ofMillis((long) (expiresIn * 1000)), null);
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    @Override
    public String toString() {
        return "OAuth2ClientCredentials[" + tokenUri.getHost() + ", clientId=" + clientId + "]";
    }

    /** Builder; the secret is only read when a token is requested. */
    public static final class Builder {
        private final URI tokenUri;
        private String clientId;
        private Supplier<String> clientSecret;
        private final List<String> scopes = new ArrayList<>();
        private String audience;
        private ClientAuthentication authentication = ClientAuthentication.BASIC_HEADER;
        private ReqHelmeClient client;

        private Builder(URI tokenUri) {
            this.tokenUri = Objects.requireNonNull(tokenUri, "tokenUri");
            if (!"https".equalsIgnoreCase(tokenUri.getScheme()) && !"http".equalsIgnoreCase(tokenUri.getScheme())) {
                throw new IllegalArgumentException("Token URI must be http or https");
            }
        }

        public Builder clientId(String value) {
            this.clientId = value;
            return this;
        }

        public Builder clientSecret(String value) {
            Objects.requireNonNull(value, "clientSecret");
            this.clientSecret = () -> value;
            return this;
        }

        /** Secret read on each acquisition, e.g. from a vault, so rotation needs no restart. */
        public Builder clientSecret(Supplier<String> value) {
            this.clientSecret = value;
            return this;
        }

        public Builder scope(String... values) {
            scopes.addAll(List.of(values));
            return this;
        }

        public Builder audience(String value) {
            this.audience = value;
            return this;
        }

        public Builder clientAuthentication(ClientAuthentication value) {
            this.authentication = Objects.requireNonNull(value, "clientAuthentication");
            return this;
        }

        /** Client used to call the token endpoint (e.g. one with mutual TLS). It must not use this token source. */
        public Builder client(ReqHelmeClient value) {
            this.client = value;
            return this;
        }

        public OAuth2ClientCredentials build() {
            return new OAuth2ClientCredentials(this);
        }
    }
}

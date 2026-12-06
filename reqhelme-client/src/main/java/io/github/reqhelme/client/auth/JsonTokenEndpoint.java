package io.github.reqhelme.client.auth;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.convert.FormData;
import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.client.http.MediaType;
import io.github.reqhelme.core.Deadline;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Token source for non-standard login APIs that return a token in JSON.
 *
 * <pre>{@code
 * TokenSource login = JsonTokenEndpoint.builder(URI.create("https://legacy.example.com/api/login"))
 *     .formField("username", "svc-orders")
 *     .formField("password", () -> secrets.get("legacy-password"))
 *     .accessTokenPath("data.token")
 *     .expiresIn("data.ttl", ChronoUnit.SECONDS)
 *     .refreshTokenPath("data.refresh")
 *     .refresh(URI.create("https://legacy.example.com/api/refresh"), "refresh_token")
 *     .build();
 * }</pre>
 *
 * <p>Expiry comes from {@link Builder#expiresIn}, {@link Builder#expiresAt} or
 * {@link Builder#fixedLifetime}. Without any of them the token is used until the server rejects it;
 * ReqHelme never guesses a lifetime and never reads unverified JWT claims as proof.
 */
public final class JsonTokenEndpoint implements TokenSource {

    /** Form field carrying the refresh token unless configured otherwise. */
    public static final String DEFAULT_REFRESH_FIELD = "refresh_token";

    private final URI uri;
    private final HttpMethod method;
    private final Map<String, Supplier<String>> headers;
    private final Map<String, Supplier<String>> formFields;
    private final Supplier<String> jsonBody;
    private final String accessTokenPath;
    private final String expiresInPath;
    private final ChronoUnit expiresInUnit;
    private final String expiresAtPath;
    private final Duration fixedLifetime;
    private final String refreshTokenPath;
    private final URI refreshUri;
    private final String refreshField;
    private final ReqHelmeClient client;

    private JsonTokenEndpoint(Builder b) {
        this.uri = b.uri;
        this.method = b.method;
        this.headers = Map.copyOf(b.headers);
        this.formFields = new LinkedHashMap<>(b.formFields);
        this.jsonBody = b.jsonBody;
        this.accessTokenPath = Objects.requireNonNull(b.accessTokenPath, "accessTokenPath");
        this.expiresInPath = b.expiresInPath;
        this.expiresInUnit = b.expiresInUnit;
        this.expiresAtPath = b.expiresAtPath;
        this.fixedLifetime = b.fixedLifetime;
        this.refreshTokenPath = b.refreshTokenPath;
        this.refreshUri = b.refreshUri;
        this.refreshField = b.refreshField;
        this.client = b.client != null ? b.client : TokenRequests.defaultClient();
        if (jsonBody != null && !formFields.isEmpty()) {
            throw new IllegalStateException("Use either form fields or a JSON body, not both");
        }
        int expirySources = (expiresInPath != null ? 1 : 0) + (expiresAtPath != null ? 1 : 0)
                + (fixedLifetime != null ? 1 : 0);
        if (expirySources > 1) {
            throw new IllegalStateException("Configure at most one of expiresIn, expiresAt and fixedLifetime");
        }
    }

    public static Builder builder(URI uri) {
        return new Builder(uri);
    }

    @Override
    public AccessToken fetch(Deadline deadline) throws IOException {
        ReqHelmeClient.RequestBodySpec spec = client.method(method).uri(uri)
                .timeout(TokenRequests.remaining(deadline))
                .accept(MediaType.APPLICATION_JSON);
        headers.forEach((name, value) -> spec.header(name, value.get()));
        if (jsonBody != null) {
            spec.contentType(MediaType.APPLICATION_JSON).body(jsonBody.get());
        } else if (!formFields.isEmpty()) {
            FormData form = FormData.create();
            formFields.forEach((name, value) -> form.add(name, value.get()));
            spec.body(form);
        }
        return parse(TokenRequests.readJson(spec));
    }

    @Override
    public AccessToken refresh(AccessToken current, Deadline deadline) throws IOException {
        if (refreshUri == null || current.refreshToken() == null) {
            return fetch(deadline);
        }
        ReqHelmeClient.RequestBodySpec spec = client.post().uri(refreshUri)
                .timeout(TokenRequests.remaining(deadline))
                .accept(MediaType.APPLICATION_JSON)
                .body(FormData.of(refreshField, current.refreshToken()));
        headers.forEach((name, value) -> spec.header(name, value.get()));
        try {
            return parse(TokenRequests.readJson(spec));
        } catch (IOException refreshFailed) {
            return fetch(deadline);
        }
    }

    private AccessToken parse(Map<?, ?> json) throws IOException {
        String token = TokenRequests.requiredString(json, accessTokenPath);
        Duration lifetime = fixedLifetime;
        if (expiresInPath != null) {
            Double amount = TokenRequests.optionalNumber(json, expiresInPath);
            lifetime = amount == null ? null
                    : Duration.ofNanos((long) (amount * expiresInUnit.getDuration().toNanos()));
        } else if (expiresAtPath != null) {
            lifetime = untilExpiry(json);
        }
        return new AccessToken(token, lifetime, TokenRequests.optionalString(json, refreshTokenPath));
    }

    private Duration untilExpiry(Map<?, ?> json) throws IOException {
        Object raw = SimpleJson.path(json, expiresAtPath);
        if (raw == null) {
            return null;
        }
        Instant expiresAt;
        if (raw instanceof Number epochSeconds) {
            expiresAt = Instant.ofEpochSecond(epochSeconds.longValue());
        } else {
            try {
                expiresAt = Instant.parse(raw.toString());
            } catch (DateTimeParseException e) {
                throw new IOException("Token response field '" + expiresAtPath + "' is not a timestamp");
            }
        }
        Duration remaining = Duration.between(Instant.now(), expiresAt);
        return remaining.isNegative() ? Duration.ZERO : remaining;
    }

    @Override
    public String toString() {
        return "JsonTokenEndpoint[" + uri.getHost() + "]";
    }

    /** Builder. Values given as suppliers are read on each acquisition (secret rotation). */
    public static final class Builder {
        private final URI uri;
        private HttpMethod method = HttpMethod.POST;
        private final Map<String, Supplier<String>> headers = new LinkedHashMap<>();
        private final Map<String, Supplier<String>> formFields = new LinkedHashMap<>();
        private Supplier<String> jsonBody;
        private String accessTokenPath;
        private String expiresInPath;
        private ChronoUnit expiresInUnit = ChronoUnit.SECONDS;
        private String expiresAtPath;
        private Duration fixedLifetime;
        private String refreshTokenPath;
        private URI refreshUri;
        private String refreshField = DEFAULT_REFRESH_FIELD;
        private ReqHelmeClient client;

        private Builder(URI uri) {
            this.uri = Objects.requireNonNull(uri, "uri");
        }

        public Builder method(HttpMethod value) {
            this.method = Objects.requireNonNull(value, "method");
            return this;
        }

        public Builder header(String name, String value) {
            Objects.requireNonNull(value, "value");
            headers.put(name, () -> value);
            return this;
        }

        public Builder header(String name, Supplier<String> value) {
            headers.put(name, Objects.requireNonNull(value, "value"));
            return this;
        }

        public Builder formField(String name, String value) {
            Objects.requireNonNull(value, "value");
            formFields.put(name, () -> value);
            return this;
        }

        public Builder formField(String name, Supplier<String> value) {
            formFields.put(name, Objects.requireNonNull(value, "value"));
            return this;
        }

        /** Raw JSON request body (built by the caller, e.g. with secrets from a vault). */
        public Builder jsonBody(Supplier<String> body) {
            this.jsonBody = Objects.requireNonNull(body, "body");
            return this;
        }

        /** Dotted path to the token, e.g. {@code access_token} or {@code data.token}. */
        public Builder accessTokenPath(String path) {
            this.accessTokenPath = path;
            return this;
        }

        /** Relative lifetime field, e.g. {@code expires_in} in seconds. */
        public Builder expiresIn(String path, ChronoUnit unit) {
            this.expiresInPath = Objects.requireNonNull(path, "path");
            this.expiresInUnit = Objects.requireNonNull(unit, "unit");
            return this;
        }

        /** Absolute expiry field: epoch seconds or an ISO-8601 instant. */
        public Builder expiresAt(String path) {
            this.expiresAtPath = Objects.requireNonNull(path, "path");
            return this;
        }

        /** Lifetime documented by the provider when the response does not say. */
        public Builder fixedLifetime(Duration lifetime) {
            this.fixedLifetime = Objects.requireNonNull(lifetime, "lifetime");
            return this;
        }

        public Builder refreshTokenPath(String path) {
            this.refreshTokenPath = path;
            return this;
        }

        /** Refresh endpoint receiving the refresh token as a form field; falls back to a new login on failure. */
        public Builder refresh(URI endpoint, String field) {
            this.refreshUri = Objects.requireNonNull(endpoint, "endpoint");
            this.refreshField = Objects.requireNonNull(field, "field");
            return this;
        }

        public Builder client(ReqHelmeClient value) {
            this.client = value;
            return this;
        }

        public JsonTokenEndpoint build() {
            return new JsonTokenEndpoint(this);
        }
    }
}

package io.github.reqhelme.examples.demo.client;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.auth.Auth;
import io.github.reqhelme.client.auth.JsonTokenEndpoint;
import io.github.reqhelme.client.convert.TypeRef;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.time.temporal.ChronoUnit;
import java.util.Map;

/**
 * Client for an API with a non-standard login (form in, token nested in JSON out). Built in Java
 * from the injected immutable builder, so it still gets reqhelme.defaults, the application's
 * JsonMapper and global customizers.
 */
@Component
public class LegacyApiClient {

    private static final String LOGIN_PATH = "/login";
    private static final String PROFILE_PATH = "/protected/profile";
    private static final TypeRef<Map<String, Object>> JSON_OBJECT = new TypeRef<>() {
    };

    private final ReqHelmeClient client;

    public LegacyApiClient(ReqHelmeClient.Builder builder,
                           @Value("${external.downstream.base-url}") String baseUrl,
                           @Value("${external.downstream.auth.login-user}") String user,
                           @Value("${external.downstream.auth.login-password}") String password) {
        JsonTokenEndpoint login = JsonTokenEndpoint.builder(URI.create(baseUrl + LOGIN_PATH))
                .formField("user", user)
                .formField("password", () -> password)
                .accessTokenPath("data.session.token")
                .expiresIn("data.ttlMs", ChronoUnit.MILLIS)
                .build();
        this.client = builder.name("legacy").baseUrl(baseUrl)
                .auth(Auth.tokens(login), URI.create(baseUrl).getHost())
                .build();
    }

    public Map<String, Object> profile() {
        return client.get().uri(PROFILE_PATH).retrieve().body(JSON_OBJECT);
    }

    @PreDestroy
    void close() {
        client.close();
    }
}

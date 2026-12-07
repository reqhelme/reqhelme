package io.github.reqhelme.examples.downstream.controller;

import io.github.reqhelme.examples.downstream.service.ScenarioState;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Synthetic identity provider and a protected API. Credentials are local test values from
 * {@code downstream.yml}; tokens are random and kept in memory.
 */
@RestController
public class AuthController {

    static final String TOKEN_COUNTER = "auth.token";
    static final String LOGIN_COUNTER = "auth.login";
    static final String PROTECTED_COUNTER = "auth.protected";
    private static final String BEARER = "Bearer ";
    private static final String BASIC = "Basic ";
    private static final String INVALID_TOKEN = "Bearer error=\"invalid_token\"";
    private static final String GRANT_CLIENT_CREDENTIALS = "client_credentials";

    private final ScenarioState state;
    private final String clientId;
    private final String clientSecret;
    private final String loginUser;
    private final String loginPassword;
    private final Duration tokenTtl;
    private final Map<String, Instant> tokens = new ConcurrentHashMap<>();

    public AuthController(ScenarioState state,
                          @Value("${downstream.auth.client-id}") String clientId,
                          @Value("${downstream.auth.client-secret}") String clientSecret,
                          @Value("${downstream.auth.login-user}") String loginUser,
                          @Value("${downstream.auth.login-password}") String loginPassword,
                          @Value("${downstream.auth.token-ttl}") Duration tokenTtl) {
        this.state = state;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.loginUser = loginUser;
        this.loginPassword = loginPassword;
        this.tokenTtl = tokenTtl;
    }

    /** OAuth2 client-credentials grant with HTTP Basic client authentication. */
    @PostMapping(value = "/oauth/token", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<Map<String, Object>> token(@RequestHeader(value = HttpHeaders.AUTHORIZATION,
            required = false) String authorization, @RequestParam("grant_type") String grantType,
                                                     @RequestParam(value = "ttlSeconds", required = false) Long ttl) {
        state.hit(TOKEN_COUNTER);
        String expected = BASIC + Base64.getEncoder()
                .encodeToString((clientId + ":" + clientSecret).getBytes(StandardCharsets.UTF_8));
        if (!expected.equals(authorization) || !GRANT_CLIENT_CREDENTIALS.equals(grantType)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "invalid_client"));
        }
        Duration lifetime = ttl == null ? tokenTtl : Duration.ofSeconds(ttl);
        String token = issue(lifetime);
        return ResponseEntity.ok(Map.of("access_token", token, "token_type", "Bearer",
                "expires_in", lifetime.toSeconds()));
    }

    /** A non-standard login: form fields in, token nested in JSON out. */
    @PostMapping(value = "/login", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<Map<String, Object>> login(@RequestParam String user, @RequestParam String password) {
        state.hit(LOGIN_COUNTER);
        if (!loginUser.equals(user) || !loginPassword.equals(password)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "bad credentials"));
        }
        String token = issue(tokenTtl);
        return ResponseEntity.ok(Map.of("data", Map.of("session", Map.of("token", token),
                "ttlMs", tokenTtl.toMillis())));
    }

    /** Revokes a token; the next call with it gets 401 {@code invalid_token}. */
    @PostMapping("/oauth/revoke")
    public ResponseEntity<Void> revoke(@RequestParam String token) {
        tokens.remove(token);
        return ResponseEntity.noContent().build();
    }

    /** Revokes every token, to simulate key rotation on the server. */
    @PostMapping("/oauth/revoke-all")
    public ResponseEntity<Void> revokeAll() {
        tokens.clear();
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/protected/profile")
    public ResponseEntity<Map<String, Object>> profile(@RequestHeader(value = HttpHeaders.AUTHORIZATION,
            required = false) String authorization) {
        state.hit(PROTECTED_COUNTER);
        if (authorization == null || !authorization.startsWith(BEARER)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        String token = authorization.substring(BEARER.length());
        Instant expires = tokens.get(token);
        if (expires == null || expires.isBefore(Instant.now())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.WWW_AUTHENTICATE, INVALID_TOKEN)
                    .build();
        }
        return ResponseEntity.ok(Map.of("subject", clientId, "tokenSuffix", token.substring(token.length() - 4)));
    }

    private String issue(Duration lifetime) {
        String token = UUID.randomUUID().toString();
        tokens.put(token, Instant.now().plus(lifetime));
        return token;
    }
}

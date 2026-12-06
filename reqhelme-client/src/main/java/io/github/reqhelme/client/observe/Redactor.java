package io.github.reqhelme.client.observe;

import io.github.reqhelme.client.http.HttpHeaders;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Masks sensitive header values and strips control characters (log injection). The built-in
 * denylist always applies; additional names can be added but built-in ones cannot be removed.
 * Header names containing {@code token}, {@code secret}, {@code password}, {@code apikey},
 * {@code api-key}, {@code session} or {@code credential} are masked as well.
 */
public final class Redactor {

    public static final String MASK = "***";

    private static final Set<String> ALWAYS = Set.of(
            lower(HttpHeaders.AUTHORIZATION), lower(HttpHeaders.PROXY_AUTHORIZATION), lower(HttpHeaders.COOKIE),
            lower(HttpHeaders.SET_COOKIE), "x-api-key", "api-key", "x-auth-token", "x-csrf-token");
    private static final List<String> FRAGMENTS = List.of("token", "secret", "password", "apikey", "api-key",
            "session", "credential");
    private static final int MAX_VALUE_LENGTH = 512;

    private static final Redactor DEFAULT = new Redactor(Set.of());

    private final Set<String> extra;

    private Redactor(Set<String> extra) {
        this.extra = extra;
    }

    private static String lower(String headerName) {
        return headerName.toLowerCase(Locale.ROOT);
    }

    public static Redactor defaults() {
        return DEFAULT;
    }

    /** Masks these headers in addition to the built-in list. */
    public Redactor withSensitiveHeaders(String... names) {
        Set<String> combined = new HashSet<>(extra);
        for (String name : names) {
            combined.add(name.toLowerCase(Locale.ROOT));
        }
        return new Redactor(Set.copyOf(combined));
    }

    public boolean isSensitive(String headerName) {
        String lower = headerName.toLowerCase(Locale.ROOT);
        if (ALWAYS.contains(lower) || extra.contains(lower)) {
            return true;
        }
        for (String fragment : FRAGMENTS) {
            if (lower.contains(fragment)) {
                return true;
            }
        }
        return false;
    }

    /** A read-only copy with sensitive values masked and all values sanitized. */
    public HttpHeaders redact(HttpHeaders headers) {
        HttpHeaders copy = new HttpHeaders();
        headers.forEach((name, values) -> {
            if (isSensitive(name)) {
                copy.set(name, MASK);
            } else {
                for (String value : values) {
                    copy.add(name, sanitize(value));
                }
            }
        });
        return copy.readOnly();
    }

    /** Removes control characters and truncates long values. */
    public static String sanitize(String value) {
        if (value == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder(Math.min(value.length(), MAX_VALUE_LENGTH + 3));
        for (int i = 0; i < value.length() && sb.length() < MAX_VALUE_LENGTH; i++) {
            char c = value.charAt(i);
            sb.append(Character.isISOControl(c) ? ' ' : c);
        }
        if (value.length() > MAX_VALUE_LENGTH) {
            sb.append("...");
        }
        return sb.toString();
    }
}

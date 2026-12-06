package io.github.reqhelme.client.auth;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.core.Deadline;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/** Shared plumbing for token endpoints: deadline handling, bounded response reading, JSON parsing. */
final class TokenRequests {

    private static final int MAX_TOKEN_RESPONSE_BYTES = 64 * 1024;

    private TokenRequests() {
    }

    /** Client for token endpoints when none is supplied; it has no auth of its own, so no recursion. */
    static ReqHelmeClient defaultClient() {
        return Holder.CLIENT;
    }

    static Duration remaining(Deadline deadline) throws IOException {
        long nanos = deadline.remainingNanos();
        if (nanos <= 0) {
            throw new IOException("Token request deadline expired");
        }
        return Duration.ofNanos(nanos);
    }

    /** Runs the exchange and returns the parsed JSON object; non-2xx responses fail without exposing the body. */
    static Map<?, ?> readJson(ReqHelmeClient.RequestHeadersSpec<?> spec) throws IOException {
        return spec.exchange((request, response) -> {
            int status = response.status().value();
            if (status / 100 != 2) {
                throw new IOException("Token endpoint returned HTTP " + status);
            }
            byte[] bytes = response.body().readNBytes(MAX_TOKEN_RESPONSE_BYTES + 1);
            if (bytes.length > MAX_TOKEN_RESPONSE_BYTES) {
                throw new IOException("Token response is too large");
            }
            Object parsed;
            try {
                parsed = SimpleJson.parse(new String(bytes, StandardCharsets.UTF_8));
            } catch (IllegalArgumentException e) {
                throw new IOException("Token response is not valid JSON", e);
            }
            if (!(parsed instanceof Map<?, ?> map)) {
                throw new IOException("Token response is not a JSON object");
            }
            return map;
        });
    }

    static String requiredString(Map<?, ?> json, String path) throws IOException {
        Object value = SimpleJson.path(json, path);
        if (!(value instanceof String s) || s.isBlank()) {
            throw new IOException("Token response has no string at '" + path + "'");
        }
        return s;
    }

    static String optionalString(Map<?, ?> json, String path) {
        Object value = path == null ? null : SimpleJson.path(json, path);
        return value instanceof String s && !s.isBlank() ? s : null;
    }

    /** A number at {@code path}, accepting numeric strings; {@code null} if absent. */
    static Double optionalNumber(Map<?, ?> json, String path) throws IOException {
        Object value = path == null ? null : SimpleJson.path(json, path);
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        if (value instanceof String s) {
            try {
                return Double.parseDouble(s.trim());
            } catch (NumberFormatException e) {
                throw new IOException("Token response field '" + path + "' is not a number");
            }
        }
        throw new IOException("Token response field '" + path + "' is not a number");
    }

    private static final class Holder {
        static final ReqHelmeClient CLIENT = ReqHelmeClient.builder().timeout(Duration.ofSeconds(30)).build();
    }
}

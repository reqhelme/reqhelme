package io.github.reqhelme.client.webhook;

import io.github.reqhelme.client.http.HttpHeaders;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Verifies incoming webhooks and callbacks before your code trusts them: HMAC signature over the
 * raw body (and optionally a timestamp), a freshness window against replays of old deliveries, and
 * duplicate detection by delivery id. Framework-neutral: pass the request headers and the raw body
 * bytes exactly as received (before any JSON parsing).
 *
 * <pre>{@code
 * WebhookVerifier verifier = WebhookVerifier.builder()
 *         .signatureHeader("X-Signature")
 *         .signaturePrefix("sha256=")
 *         .secret(() -> secrets.webhookKey())
 *         .timestampHeader("X-Timestamp")             // seconds since the epoch
 *         .signedPayload(SignedPayload.TIMESTAMP_DOT_BODY)
 *         .idHeader("X-Delivery-Id")
 *         .replayGuard(InMemoryReplayGuard.create(100_000))
 *         .build();
 *
 * VerifiedWebhook webhook = verifier.verify(headers, body);   // throws WebhookVerificationException
 * }</pre>
 *
 * <p>Signatures are compared in constant time. Several secrets can be configured during a key
 * rotation; any of them may match. Thread-safe once built.
 */
public final class WebhookVerifier {

    /** How the signed bytes are formed from timestamp and body. */
    public enum SignedPayload {
        /** The raw body only. */
        BODY,
        /** {@code <timestamp>.<body>}, as used by several providers. */
        TIMESTAMP_DOT_BODY
    }

    /** Text encoding of the signature in the header. */
    public enum Encoding {
        HEX,
        BASE64
    }

    /** A webhook that passed verification. */
    public record VerifiedWebhook(String id, Instant timestamp, HttpHeaders headers, byte[] body) {

        public String bodyAsString() {
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    private static final String DEFAULT_ALGORITHM = "HmacSHA256";
    private static final byte TIMESTAMP_SEPARATOR = '.';
    private static final String SIGNATURE_SEPARATOR = ",";

    private final String signatureHeader;
    private final String signaturePrefix;
    private final Encoding encoding;
    private final String algorithm;
    private final List<Supplier<byte[]>> secrets;
    private final String timestampHeader;
    private final Duration tolerance;
    private final SignedPayload signedPayload;
    private final String idHeader;
    private final ReplayGuard replayGuard;
    private final int maxBodyBytes;
    private final Clock clock;

    private WebhookVerifier(Builder builder) {
        this.signatureHeader = builder.signatureHeader;
        this.signaturePrefix = builder.signaturePrefix;
        this.encoding = builder.encoding;
        this.algorithm = builder.algorithm;
        this.secrets = List.copyOf(builder.secrets);
        this.timestampHeader = builder.timestampHeader;
        this.tolerance = builder.tolerance;
        this.signedPayload = builder.signedPayload;
        this.idHeader = builder.idHeader;
        this.replayGuard = builder.replayGuard;
        this.maxBodyBytes = builder.maxBodyBytes;
        this.clock = builder.clock;
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * @param headers request headers as received
     * @param body    raw body bytes as received
     * @throws WebhookVerificationException if the webhook must not be processed
     */
    public VerifiedWebhook verify(HttpHeaders headers, byte[] body) {
        Objects.requireNonNull(headers, "headers");
        Objects.requireNonNull(body, "body");
        if (body.length > maxBodyBytes) {
            throw new WebhookVerificationException(WebhookVerificationException.Reason.TOO_LARGE);
        }
        Instant timestamp = null;
        String timestampText = null;
        if (timestampHeader != null) {
            timestampText = headers.getFirst(timestampHeader);
            if (timestampText == null || timestampText.isBlank()) {
                throw new WebhookVerificationException(WebhookVerificationException.Reason.MISSING_TIMESTAMP);
            }
            timestampText = timestampText.trim();
            try {
                timestamp = Instant.ofEpochSecond(Long.parseLong(timestampText));
            } catch (NumberFormatException e) {
                throw new WebhookVerificationException(WebhookVerificationException.Reason.INVALID_TIMESTAMP);
            }
            Duration age = Duration.between(timestamp, clock.instant()).abs();
            if (age.compareTo(tolerance) > 0) {
                throw new WebhookVerificationException(WebhookVerificationException.Reason.STALE_TIMESTAMP);
            }
        }
        verifySignature(headers, signedBytes(timestampText, body));
        String id = null;
        if (idHeader != null) {
            id = headers.getFirst(idHeader);
            if (id == null || id.isBlank()) {
                throw new WebhookVerificationException(WebhookVerificationException.Reason.MISSING_ID);
            }
            if (replayGuard != null && !replayGuard.firstSeen(id, clock.instant().plus(tolerance.multipliedBy(2)))) {
                throw new WebhookVerificationException(WebhookVerificationException.Reason.REPLAYED);
            }
        }
        return new VerifiedWebhook(id, timestamp, headers, body);
    }

    private byte[] signedBytes(String timestampText, byte[] body) {
        if (signedPayload == SignedPayload.BODY) {
            return body;
        }
        byte[] prefix = timestampText.getBytes(StandardCharsets.UTF_8);
        byte[] signed = new byte[prefix.length + 1 + body.length];
        System.arraycopy(prefix, 0, signed, 0, prefix.length);
        signed[prefix.length] = TIMESTAMP_SEPARATOR;
        System.arraycopy(body, 0, signed, prefix.length + 1, body.length);
        return signed;
    }

    private void verifySignature(HttpHeaders headers, byte[] signed) {
        List<String> values = headers.get(signatureHeader);
        if (values.isEmpty()) {
            throw new WebhookVerificationException(WebhookVerificationException.Reason.MISSING_SIGNATURE);
        }
        List<byte[]> presented = new ArrayList<>();
        for (String value : values) {
            for (String part : value.split(SIGNATURE_SEPARATOR)) {
                byte[] decoded = decode(part.trim());
                if (decoded != null) {
                    presented.add(decoded);
                }
            }
        }
        for (Supplier<byte[]> secret : secrets) {
            byte[] expected = hmac(secret.get(), signed);
            for (byte[] candidate : presented) {
                if (MessageDigest.isEqual(expected, candidate)) {
                    return;
                }
            }
        }
        throw new WebhookVerificationException(WebhookVerificationException.Reason.INVALID_SIGNATURE);
    }

    private byte[] decode(String value) {
        String text = value;
        if (signaturePrefix != null) {
            if (!text.regionMatches(true, 0, signaturePrefix, 0, signaturePrefix.length())) {
                return null;
            }
            text = text.substring(signaturePrefix.length());
        }
        try {
            return encoding == Encoding.HEX ? HexFormat.of().parseHex(text.toLowerCase(Locale.ROOT))
                    : Base64.getDecoder().decode(text);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance(algorithm);
            mac.init(new SecretKeySpec(key, algorithm));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(algorithm + " is not available", e);
        }
    }

    @Override
    public String toString() {
        return "WebhookVerifier[" + signatureHeader + ", " + algorithm + "]";
    }

    /** Verifier settings. Not thread-safe. */
    public static final class Builder {

        private String signatureHeader;
        private String signaturePrefix;
        private Encoding encoding = Encoding.HEX;
        private String algorithm = DEFAULT_ALGORITHM;
        private final List<Supplier<byte[]>> secrets = new ArrayList<>();
        private String timestampHeader;
        private Duration tolerance = Duration.ofMinutes(5);
        private SignedPayload signedPayload = SignedPayload.BODY;
        private String idHeader;
        private ReplayGuard replayGuard;
        private int maxBodyBytes = 1024 * 1024;
        private Clock clock = Clock.systemUTC();

        private Builder() {
        }

        /** Header carrying the signature (required). Several comma-separated signatures are accepted. */
        public Builder signatureHeader(String name) {
            this.signatureHeader = Objects.requireNonNull(name, "name");
            return this;
        }

        /** Text before the signature, e.g. {@code sha256=}; compared case-insensitively. */
        public Builder signaturePrefix(String prefix) {
            this.signaturePrefix = prefix;
            return this;
        }

        public Builder encoding(Encoding value) {
            this.encoding = Objects.requireNonNull(value, "encoding");
            return this;
        }

        /** {@code Mac} algorithm; default {@code HmacSHA256}. */
        public Builder algorithm(String value) {
            this.algorithm = Objects.requireNonNull(value, "algorithm");
            return this;
        }

        /** A signing secret; call again for each additional secret accepted during a rotation. */
        public Builder secret(Supplier<byte[]> secret) {
            secrets.add(Objects.requireNonNull(secret, "secret"));
            return this;
        }

        /** Header with the send time in seconds since the epoch; enables the freshness check. */
        public Builder timestampHeader(String name) {
            this.timestampHeader = name;
            return this;
        }

        /** Accepted clock difference for timestamps (default 5 minutes). */
        public Builder tolerance(Duration value) {
            Objects.requireNonNull(value, "tolerance");
            if (value.isNegative() || value.isZero()) {
                throw new IllegalArgumentException("tolerance must be positive");
            }
            this.tolerance = value;
            return this;
        }

        public Builder signedPayload(SignedPayload value) {
            this.signedPayload = Objects.requireNonNull(value, "signedPayload");
            return this;
        }

        /** Header with a unique delivery id; required when set, and checked by the replay guard. */
        public Builder idHeader(String name) {
            this.idHeader = name;
            return this;
        }

        public Builder replayGuard(ReplayGuard guard) {
            this.replayGuard = guard;
            return this;
        }

        /** Larger bodies are rejected before any work (default 1 MiB). */
        public Builder maxBodyBytes(int value) {
            if (value < 1) {
                throw new IllegalArgumentException("maxBodyBytes must be >= 1");
            }
            this.maxBodyBytes = value;
            return this;
        }

        /** For tests. */
        public Builder clock(Clock value) {
            this.clock = Objects.requireNonNull(value, "clock");
            return this;
        }

        public WebhookVerifier build() {
            if (signatureHeader == null) {
                throw new IllegalStateException("signatureHeader is required");
            }
            if (secrets.isEmpty()) {
                throw new IllegalStateException("at least one secret is required");
            }
            if (signedPayload == SignedPayload.TIMESTAMP_DOT_BODY && timestampHeader == null) {
                throw new IllegalStateException("TIMESTAMP_DOT_BODY needs a timestampHeader");
            }
            if (replayGuard != null && idHeader == null) {
                throw new IllegalStateException("a replayGuard needs an idHeader");
            }
            return new WebhookVerifier(this);
        }
    }
}

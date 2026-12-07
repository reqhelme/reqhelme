package io.github.reqhelme.client.auth;

import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.client.http.ClientResponse;
import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.client.http.RequestBody;
import io.github.reqhelme.client.interceptor.ClientInterceptor;
import io.github.reqhelme.core.exception.ReqHelmeConfigurationException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Signs requests with an HMAC so the server can check who sent them and that they were not changed.
 *
 * <p>Per signed request it adds:
 * <ul>
 *   <li>{@code Content-Digest: sha-256=:<base64>:} (RFC 9530) over the exact body bytes;</li>
 *   <li>a timestamp header (default {@code X-Signature-Timestamp}, epoch seconds) for the server's replay window;</li>
 *   <li>a signature header (default {@code X-Signature}):
 *       {@code keyId="<id>",algorithm="hmac-sha256",signature="<base64>"}.</li>
 * </ul>
 * The signed string is, one item per line: method, path with raw query, lower-case host[:port],
 * timestamp, content digest. Servers with a different scheme can supply their own
 * {@link Builder#canonicalString canonical string}.
 *
 * <p>Requests go out signed only to {@link Builder#hosts the hosts given}; others pass through
 * untouched, so a redirect or a mistyped URI never carries a signature for another service. The
 * secret is read from its supplier on each request (rotation needs no restart) and never appears
 * in headers, logs or exceptions. Streaming bodies cannot be digested in advance and are refused
 * unless {@link Builder#allowUnsignedStreamingBodies()} is set. Retries resend the same signed
 * request, so the timestamp is the time of the first attempt.
 *
 * <p>Register it as the last request interceptor so the body and headers it signs are final.
 */
public final class HmacRequestSigner implements ClientInterceptor {

    /** Inputs to the canonical string. */
    public record SigningInput(HttpMethod method, URI uri, long epochSeconds, String contentDigest) {
    }

    private static final String HMAC_SHA256 = "HmacSHA256";
    private static final String ALGORITHM_NAME = "hmac-sha256";
    private static final String SHA_256 = "SHA-256";
    private static final String DIGEST_PREFIX = "sha-256=:";
    private static final String DIGEST_SUFFIX = ":";
    private static final String UNSIGNED_PAYLOAD = "UNSIGNED-PAYLOAD";
    private static final String CONTENT_DIGEST = "Content-Digest";
    private static final String DEFAULT_TIMESTAMP_HEADER = "X-Signature-Timestamp";
    private static final String DEFAULT_SIGNATURE_HEADER = "X-Signature";
    private static final int FILE_BUFFER = 8192;

    private final String keyId;
    private final Supplier<byte[]> secret;
    private final Set<String> hosts;
    private final String timestampHeader;
    private final String signatureHeader;
    private final Function<SigningInput, String> canonical;
    private final boolean allowUnsignedStreaming;
    private final Clock clock;

    private HmacRequestSigner(Builder builder) {
        this.keyId = builder.keyId;
        this.secret = builder.secret;
        this.hosts = Set.copyOf(builder.hosts);
        this.timestampHeader = builder.timestampHeader;
        this.signatureHeader = builder.signatureHeader;
        this.canonical = builder.canonical;
        this.allowUnsignedStreaming = builder.allowUnsignedStreaming;
        this.clock = builder.clock;
    }

    /**
     * @param keyId  identifier the server uses to look up the key (not secret)
     * @param secret supplies the current key bytes; called per request
     */
    public static Builder builder(String keyId, Supplier<byte[]> secret) {
        return new Builder(keyId, secret);
    }

    @Override
    public ClientResponse intercept(ClientRequest request, Chain chain) throws IOException {
        String host = request.uri().getHost();
        if (host == null || !hosts.contains(host.toLowerCase(Locale.ROOT))) {
            return chain.proceed(request);
        }
        long now = clock.instant().getEpochSecond();
        String digest = contentDigest(request.body());
        String signature = sign(canonical.apply(new SigningInput(request.method(), request.uri(), now, digest)));
        ClientRequest.Builder signed = request.mutate();
        signed.headers().set(CONTENT_DIGEST, digest);
        signed.headers().set(timestampHeader, Long.toString(now));
        signed.headers().set(signatureHeader, "keyId=\"" + keyId + "\",algorithm=\"" + ALGORITHM_NAME
                + "\",signature=\"" + signature + "\"");
        return chain.proceed(signed.build());
    }

    /** The default canonical string described in the class documentation. */
    public static String defaultCanonicalString(SigningInput input) {
        URI uri = input.uri();
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        if (uri.getRawQuery() != null) {
            path = path + '?' + uri.getRawQuery();
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT) + (uri.getPort() == -1 ? "" : ":" + uri.getPort());
        return input.method().name() + '\n' + path + '\n' + host + '\n' + input.epochSeconds() + '\n'
                + input.contentDigest();
    }

    private String sign(String canonicalString) {
        byte[] supplied = secret.get();
        if (supplied == null || supplied.length == 0) {
            throw new ReqHelmeConfigurationException("HMAC secret for key '" + keyId + "' is empty");
        }
        // work on a copy so wiping it never touches the supplier's own array
        byte[] key = supplied.clone();
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(key, HMAC_SHA256));
            return Base64.getEncoder().encodeToString(mac.doFinal(canonicalString.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 is not available", e);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    private String contentDigest(RequestBody body) throws IOException {
        MessageDigest sha256 = sha256();
        switch (body) {
            case RequestBody.Empty empty -> {
                // digest of zero bytes
            }
            case RequestBody.Bytes bytes -> sha256.update(bytes.bytes());
            case RequestBody.File file -> {
                try (InputStream in = Files.newInputStream(file.path())) {
                    byte[] buffer = new byte[FILE_BUFFER];
                    int n;
                    while ((n = in.read(buffer)) > 0) {
                        sha256.update(buffer, 0, n);
                    }
                }
            }
            case RequestBody.Streaming streaming -> {
                if (!allowUnsignedStreaming) {
                    throw new ReqHelmeConfigurationException("Streaming request bodies cannot be signed; "
                            + "buffer the body or allow unsigned streaming bodies explicitly");
                }
                return UNSIGNED_PAYLOAD;
            }
        }
        return DIGEST_PREFIX + Base64.getEncoder().encodeToString(sha256.digest()) + DIGEST_SUFFIX;
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance(SHA_256);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    @Override
    public String toString() {
        return "HmacRequestSigner[keyId=" + keyId + ", hosts=" + hosts + "]";
    }

    public static final class Builder {

        private final String keyId;
        private final Supplier<byte[]> secret;
        private final Set<String> hosts = new HashSet<>();
        private String timestampHeader = DEFAULT_TIMESTAMP_HEADER;
        private String signatureHeader = DEFAULT_SIGNATURE_HEADER;
        private Function<SigningInput, String> canonical = HmacRequestSigner::defaultCanonicalString;
        private boolean allowUnsignedStreaming;
        private Clock clock = Clock.systemUTC();

        private Builder(String keyId, Supplier<byte[]> secret) {
            this.keyId = Objects.requireNonNull(keyId, "keyId");
            this.secret = Objects.requireNonNull(secret, "secret");
        }

        /** Hosts whose requests are signed. Required. */
        public Builder hosts(String... hosts) {
            for (String host : hosts) {
                this.hosts.add(Objects.requireNonNull(host, "host").toLowerCase(Locale.ROOT));
            }
            return this;
        }

        public Builder timestampHeader(String name) {
            this.timestampHeader = Objects.requireNonNull(name, "name");
            return this;
        }

        public Builder signatureHeader(String name) {
            this.signatureHeader = Objects.requireNonNull(name, "name");
            return this;
        }

        /** Replaces the string that is signed, for servers with their own scheme. */
        public Builder canonicalString(Function<SigningInput, String> canonical) {
            this.canonical = Objects.requireNonNull(canonical, "canonical");
            return this;
        }

        /** Signs streaming bodies with {@code UNSIGNED-PAYLOAD} instead of refusing them. */
        public Builder allowUnsignedStreamingBodies() {
            this.allowUnsignedStreaming = true;
            return this;
        }

        public Builder clock(Clock clock) {
            this.clock = Objects.requireNonNull(clock, "clock");
            return this;
        }

        public HmacRequestSigner build() {
            if (hosts.isEmpty()) {
                throw new IllegalStateException("Name the hosts whose requests should be signed");
            }
            return new HmacRequestSigner(this);
        }
    }
}

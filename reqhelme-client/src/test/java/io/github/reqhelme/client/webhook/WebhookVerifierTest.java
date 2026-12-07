package io.github.reqhelme.client.webhook;

import io.github.reqhelme.client.http.HttpHeaders;
import org.assertj.core.api.ThrowableAssert;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebhookVerifierTest {

    private static final String HMAC = "HmacSHA256";
    private static final byte[] SECRET = "current-secret".getBytes(StandardCharsets.UTF_8);
    private static final byte[] OLD_SECRET = "old-secret".getBytes(StandardCharsets.UTF_8);
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
    private static final String BODY_TEXT = "{\"event\":\"job.done\",\"id\":\"job-1\"}";
    private static final byte[] BODY = BODY_TEXT.getBytes(StandardCharsets.UTF_8);

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    private static String sign(byte[] secret, String payload) throws Exception {
        Mac mac = Mac.getInstance(HMAC);
        mac.init(new SecretKeySpec(secret, HMAC));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
    }

    private WebhookVerifier verifier(InMemoryReplayGuard guard) {
        return WebhookVerifier.builder()
                .signatureHeader("X-Signature").signaturePrefix("sha256=")
                .secret(() -> SECRET).secret(() -> OLD_SECRET)
                .timestampHeader("X-Timestamp").signedPayload(WebhookVerifier.SignedPayload.TIMESTAMP_DOT_BODY)
                .idHeader("X-Delivery-Id").replayGuard(guard)
                .clock(clock)
                .build();
    }

    private static HttpHeaders headers(String signature, long timestamp, String id) {
        return new HttpHeaders().set("X-Signature", signature).set("X-Timestamp", Long.toString(timestamp))
                .set("X-Delivery-Id", id);
    }

    private static String payload(long timestamp) {
        return timestamp + "." + BODY_TEXT;
    }

    private static void assertReason(ThrowableAssert.ThrowingCallable call, WebhookVerificationException.Reason reason) {
        assertThatThrownBy(call).isInstanceOfSatisfying(WebhookVerificationException.class,
                e -> assertThat(e.getReason()).isEqualTo(reason));
    }

    @Test
    void acceptsValidSignaturesFromCurrentAndPreviousSecret() throws Exception {
        WebhookVerifier verifier = verifier(InMemoryReplayGuard.create(100, clock));
        long ts = NOW.getEpochSecond();
        WebhookVerifier.VerifiedWebhook webhook = verifier.verify(headers(sign(SECRET, payload(ts)), ts, "d1"), BODY);
        assertThat(webhook.id()).isEqualTo("d1");
        assertThat(webhook.bodyAsString()).contains("job.done");
        assertThat(verifier.verify(headers(sign(OLD_SECRET, payload(ts)), ts, "d2"), BODY).id()).isEqualTo("d2");
    }

    @Test
    void rejectsTamperedBodiesWrongSecretsAndMissingSignatures() throws Exception {
        WebhookVerifier verifier = verifier(InMemoryReplayGuard.create(100, clock));
        long ts = NOW.getEpochSecond();
        String signature = sign(SECRET, payload(ts));
        byte[] tampered = BODY_TEXT.replace("job-1", "job-2").getBytes(StandardCharsets.UTF_8);
        String wrongKey = sign("other".getBytes(StandardCharsets.UTF_8), payload(ts));

        assertReason(() -> verifier.verify(headers(signature, ts, "d1"), tampered),
                WebhookVerificationException.Reason.INVALID_SIGNATURE);
        assertReason(() -> verifier.verify(headers(wrongKey, ts, "d2"), BODY),
                WebhookVerificationException.Reason.INVALID_SIGNATURE);
        assertReason(() -> verifier.verify(new HttpHeaders().set("X-Timestamp", Long.toString(ts)), BODY),
                WebhookVerificationException.Reason.MISSING_SIGNATURE);
    }

    @Test
    void rejectsStaleTimestampsAndReplays() throws Exception {
        WebhookVerifier verifier = verifier(InMemoryReplayGuard.create(100, clock));
        long old = NOW.minus(Duration.ofMinutes(10)).getEpochSecond();
        String oldSignature = sign(SECRET, payload(old));
        assertReason(() -> verifier.verify(headers(oldSignature, old, "d1"), BODY),
                WebhookVerificationException.Reason.STALE_TIMESTAMP);

        long ts = NOW.getEpochSecond();
        HttpHeaders valid = headers(sign(SECRET, payload(ts)), ts, "d2");
        verifier.verify(valid, BODY);
        assertReason(() -> verifier.verify(valid, BODY), WebhookVerificationException.Reason.REPLAYED);
    }

    @Test
    void rejectsOversizedBodiesBeforeHashing() {
        WebhookVerifier verifier = WebhookVerifier.builder().signatureHeader("X-Signature")
                .secret(() -> SECRET).maxBodyBytes(8).build();
        assertReason(() -> verifier.verify(new HttpHeaders().set("X-Signature", "00"), BODY),
                WebhookVerificationException.Reason.TOO_LARGE);
    }

    @Test
    void replayGuardIsBounded() {
        InMemoryReplayGuard guard = InMemoryReplayGuard.create(2, clock);
        Instant later = NOW.plusSeconds(60);
        assertThat(guard.firstSeen("a", later)).isTrue();
        assertThat(guard.firstSeen("b", later)).isTrue();
        assertThat(guard.firstSeen("c", later)).isTrue();
        assertThat(guard.size()).isEqualTo(2);
        assertThat(guard.firstSeen("c", later)).isFalse();
    }
}

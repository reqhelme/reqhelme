package io.github.reqhelme.examples.demo.service;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.convert.TypeRef;
import io.github.reqhelme.client.resilience.CircuitBreakerOpenException;
import io.github.reqhelme.examples.demo.dto.DemoResult;
import io.github.reqhelme.examples.demo.exception.DownstreamUnavailableException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Map;

/** Deadlines, retry, rate limiting and fallbacks ("resilient" client) and a circuit breaker ("guarded"). */
@Service
public class ResilienceDemoService {

    private static final TypeRef<Map<String, Object>> JSON_OBJECT = new TypeRef<>() {
    };

    private final ReqHelmeClient resilient;

    private final ReqHelmeClient guarded;
    private final String faultUrl;

    public ResilienceDemoService(@Qualifier("resilient") ReqHelmeClient resilient,
                                 @Qualifier("guarded") ReqHelmeClient guarded,
                                 @Value("${external.downstream.fault-url}") String faultUrl) {
        this.resilient = resilient;
        this.guarded = guarded;
        this.faultUrl = faultUrl;
    }

    /** The fault socket drops the connection after reading the request: outcome UNKNOWN, never retried blindly. */
    public DemoResult connectionReset() {
        long start = System.nanoTime();
        String body = resilient.get().uri(faultUrl + "/anything").retrieve().body(String.class);
        return DemoResult.of("RES-005", start, body, "not reached: the transport failure surfaces as 502");
    }

    /** 503, 503, 200: three attempts, one logical request. */
    public DemoResult retry(String sequence) {
        long start = System.nanoTime();
        Map<String, Object> body = resilient.get().uri("/faults/sequence/{name}?statuses=503,503,200", sequence)
                .retrieve().body(JSON_OBJECT);
        return DemoResult.of("RES-001", start, body, "retried twice with backoff; dashboard shows attempts=3");
    }

    /** Server slower than the deadline: the hard deadline wins and the advice maps it to a 503. */
    public DemoResult deadline(long downstreamDelayMs, long timeoutMs) {
        long start = System.nanoTime();
        Map<String, Object> body = resilient.get().uri("/faults/delay?ms={ms}", downstreamDelayMs)
                .timeout(Duration.ofMillis(timeoutMs)).retrieve().body(JSON_OBJECT);
        return DemoResult.of("TIME-001", start, body, "only reached when the delay fits the timeout");
    }

    /** Trickling body: read inactivity never fires, the total deadline does. */
    public DemoResult trickle(long timeoutMs) {
        long start = System.nanoTime();
        String body = resilient.get().uri("/faults/trickle?bytes=50&intervalMs=200")
                .timeout(Duration.ofMillis(timeoutMs)).retrieve().body(String.class);
        return DemoResult.of("TIME-002", start, body, "only reached when the deadline is long enough");
    }

    /** A fallback value instead of an exception; the summary shows the original failure. */
    public DemoResult fallback() {
        long start = System.nanoTime();
        Map<String, Object> body = resilient.get().uri("/faults/status/500").retrieve()
                .bodyOrElse(JSON_OBJECT, failure -> Map.of("fallback", true, "cause",
                        failure.getClass().getSimpleName()));
        return DemoResult.of("RES-002", start, body, "typed fallback after retries");
    }

    /** Repeated 500s open the breaker; later calls fail fast without reaching the server. */
    public DemoResult circuitBreaker(int calls) {
        long start = System.nanoTime();
        int failedFast = 0;
        int reachedServer = 0;
        for (int i = 0; i < calls; i++) {
            try {
                guarded.get().uri("/faults/status/500").retrieve().toBodilessEntity();
            } catch (CircuitBreakerOpenException e) {
                failedFast++;
            } catch (DownstreamUnavailableException e) {
                reachedServer++;
            }
        }
        return DemoResult.of("RES-003", start, Map.of("reachedServer", reachedServer, "failedFast", failedFast),
                "breaker opens after 5 calls at >= 50 % failures");
    }

    /** 429 with Retry-After: the retry waits as the server asks (within the deadline). */
    public DemoResult retryAfter() {
        long start = System.nanoTime();
        Map<String, Object> body = resilient.get().uri("/faults/status/429?retryAfter=1").retrieve()
                .bodyOrElse(JSON_OBJECT, failure -> Map.of("gaveUp", failure.getClass().getSimpleName()));
        return DemoResult.of("RES-004", start, body, "attempts spaced by Retry-After");
    }
}

package io.github.reqhelme.examples.downstream.controller;

import io.github.reqhelme.examples.downstream.service.ScenarioState;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Versioned data for caching, fallback and deduplication. {@code PUT /scenario/modes/rates} with
 * {@code ok}, {@code slow} (3s) or {@code fail} (503) changes the behavior.
 */
@RestController
@RequestMapping("/cache")
public class CacheController {

    static final String RATES_COUNTER = "cache.rates";
    static final String MODE_KEY = "rates";
    private static final String MODE_OK = "ok";
    private static final String MODE_SLOW = "slow";
    private static final String MODE_FAIL = "fail";
    private static final long SLOW_MILLIS = 3_000;
    private static final String TENANT_HEADER = "X-Tenant";

    private final ScenarioState state;
    private final AtomicInteger version = new AtomicInteger(1);

    public CacheController(ScenarioState state) {
        this.state = state;
    }

    @GetMapping("/rates")
    public ResponseEntity<Map<String, Object>> rates() {
        int call = state.hit(RATES_COUNTER);
        String mode = state.mode(MODE_KEY, MODE_OK);
        if (MODE_SLOW.equals(mode)) {
            FaultController.sleep(SLOW_MILLIS);
        } else if (MODE_FAIL.equals(mode)) {
            return ResponseEntity.status(503).body(Map.of("error", "rates unavailable"));
        }
        return ResponseEntity.ok().header(HttpHeaders.ETAG, "\"v" + version.get() + "\"")
                .body(Map.of("version", version.get(), "usdAzn", 1.70, "call", call));
    }

    /** Publishes a new version of the rates. */
    @PostMapping("/rates/bump")
    public Map<String, Integer> bump() {
        return Map.of("version", version.incrementAndGet());
    }

    /** Different data per tenant header, to show identity-aware cache keys. */
    @GetMapping("/tenant")
    public Map<String, Object> tenant(@RequestHeader(value = TENANT_HEADER, required = false) String tenant) {
        state.hit("cache.tenant");
        return Map.of("tenant", String.valueOf(tenant), "limit", tenant == null ? 0 : tenant.length() * 1000);
    }

    /** Slow enough that concurrent identical calls overlap, for deduplication. */
    @GetMapping("/shared")
    public Map<String, Object> shared() {
        int call = state.hit("cache.shared");
        FaultController.sleep(500);
        return Map.of("call", call);
    }
}

package io.github.reqhelme.examples.demo.service;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.convert.TypeRef;
import io.github.reqhelme.examples.demo.dto.Customer;
import io.github.reqhelme.examples.demo.dto.DemoResult;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** GET caching, cached fallback at the deadline, revalidation and deduplication. */
@Service
public class CacheDemoService {

    private static final TypeRef<Map<String, Object>> JSON_OBJECT = new TypeRef<>() {
    };
    private static final String RATES = "/cache/rates";

    private final ReqHelmeClient customers;

    public CacheDemoService(@Qualifier("customers") ReqHelmeClient customers) {
        this.customers = customers;
    }

    /** Cache-first for 30s: a second call within that time does not reach the server. */
    public DemoResult cacheFirst() {
        long start = System.nanoTime();
        Map<String, Object> rates = customers.get().uri(RATES).cache(Duration.ofSeconds(30)).retrieve()
                .body(JSON_OBJECT);
        return DemoResult.of("CACHE-001", start, rates, "source CACHE on repeat; downstream cache.rates unchanged");
    }

    /**
     * Network-first with a stored fallback: set mode 'slow' on the downstream and this returns the last
     * good answer at the 1s deadline (outcome RECOVERED, source CACHE_FALLBACK).
     */
    public DemoResult cachedFallback() {
        long start = System.nanoTime();
        Map<String, Object> rates = customers.get().uri(RATES).timeout(Duration.ofSeconds(1))
                .cacheFallback(Duration.ofMinutes(10)).retrieve().body(JSON_OBJECT);
        return DemoResult.of("CACHE-003", start, rates, "dashboard: RECOVERED with the original timeout");
    }

    /** Stale entry with an ETag: the server answers 304 and the stored body is reused. */
    public DemoResult revalidation(long id) {
        long start = System.nanoTime();
        Customer customer = customers.get().uri("/customers/{id}", id).cache(Duration.ofMinutes(5)).retrieve()
                .body(Customer.class);
        return DemoResult.of("CACHE-004", start, customer, "second call: source REVALIDATED, downstream 304");
    }

    /** Ten identical concurrent GETs, one downstream call. */
    public DemoResult deduplication() {
        long start = System.nanoTime();
        List<CompletableFuture<Map<String, Object>>> calls = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            calls.add(customers.get().uri("/cache/shared").deduplicate().retrieve().bodyAsync(JSON_OBJECT));
        }
        List<Object> results = new ArrayList<>();
        calls.forEach(call -> results.add(call.join()));
        return DemoResult.of("CACHE-005", start, results, "all answers carry the same downstream call number");
    }
}

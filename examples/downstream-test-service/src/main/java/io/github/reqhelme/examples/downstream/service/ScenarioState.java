package io.github.reqhelme.examples.downstream.service;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Call counters and switchable behavior shared by all endpoints. Tests read the counters to verify
 * how often ReqHelme really called the downstream service, and reset everything between scenarios.
 */
@Component
public class ScenarioState {

    private final Map<String, AtomicInteger> counters = new ConcurrentHashMap<>();
    private final Map<String, String> modes = new ConcurrentHashMap<>();

    public int hit(String counter) {
        return counters.computeIfAbsent(counter, key -> new AtomicInteger()).incrementAndGet();
    }

    public int count(String counter) {
        AtomicInteger value = counters.get(counter);
        return value == null ? 0 : value.get();
    }

    public Map<String, Integer> counters() {
        Map<String, Integer> snapshot = new TreeMap<>();
        counters.forEach((key, value) -> snapshot.put(key, value.get()));
        return snapshot;
    }

    public String mode(String key, String fallback) {
        return modes.getOrDefault(key, fallback);
    }

    public void mode(String key, String value) {
        modes.put(key, value);
    }

    public void reset() {
        counters.clear();
        modes.clear();
    }
}

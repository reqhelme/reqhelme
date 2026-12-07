package io.github.reqhelme.examples.downstream.controller;

import io.github.reqhelme.examples.downstream.service.ScenarioState;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Remote asynchronous operations (202 + Location + polling) and payments with idempotency keys.
 * A payment can be made slow to produce an unknown outcome on the client; the lookup endpoint
 * then tells whether it was applied.
 */
@RestController
public class OperationController {

    static final String SUBMIT_COUNTER = "operations.submit";
    static final String POLL_COUNTER = "operations.poll";
    static final String PAYMENT_COUNTER = "payments.submit";
    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    private static final String STATE_PENDING = "PENDING";
    private static final String STATE_COMPLETED = "COMPLETED";
    private static final String STATE_FAILED = "FAILED";

    private final ScenarioState state;
    private final Map<String, Operation> operations = new ConcurrentHashMap<>();
    private final Map<String, String> operationsByKey = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Object>> payments = new ConcurrentHashMap<>();

    public OperationController(ScenarioState state) {
        this.state = state;
    }

    /**
     * Starts an operation that finishes after {@code pollsUntilDone} status polls with
     * {@code outcome} (completed or failed). The same idempotency key returns the same operation.
     */
    @PostMapping("/operations")
    public ResponseEntity<Map<String, Object>> submit(@RequestHeader(value = IDEMPOTENCY_KEY, required = false) String key,
                                                      @RequestParam(defaultValue = "3") int pollsUntilDone,
                                                      @RequestParam(defaultValue = "completed") String outcome) {
        state.hit(SUBMIT_COUNTER);
        String id = key == null ? UUID.randomUUID().toString()
                : operationsByKey.computeIfAbsent(key, k -> UUID.randomUUID().toString());
        operations.computeIfAbsent(id, k -> new Operation(pollsUntilDone, outcome.equalsIgnoreCase(STATE_FAILED)));
        return ResponseEntity.accepted().header(HttpHeaders.LOCATION, "/operations/" + id)
                .header(HttpHeaders.RETRY_AFTER, "1").body(Map.of("id", id, "state", STATE_PENDING));
    }

    @GetMapping("/operations/{id}")
    public ResponseEntity<Map<String, Object>> status(@PathVariable String id) {
        state.hit(POLL_COUNTER);
        Operation operation = operations.get(id);
        if (operation == null) {
            return ResponseEntity.notFound().build();
        }
        int poll = operation.polls.incrementAndGet();
        if (poll < operation.pollsUntilDone) {
            return ResponseEntity.accepted().body(Map.of("id", id, "state", STATE_PENDING, "poll", poll));
        }
        if (operation.fails) {
            return ResponseEntity.ok(Map.of("id", id, "state", STATE_FAILED, "reason", "validation failed"));
        }
        return ResponseEntity.ok().header(HttpHeaders.LOCATION, "/operations/" + id + "/result")
                .body(Map.of("id", id, "state", STATE_COMPLETED));
    }

    @GetMapping("/operations/{id}/result")
    public ResponseEntity<Map<String, Object>> result(@PathVariable String id) {
        return operations.containsKey(id) ? ResponseEntity.ok(Map.of("id", id, "report", "monthly-statement.pdf"))
                : ResponseEntity.notFound().build();
    }

    /** Applies a payment once per idempotency key; {@code delayMs} delays the answer after applying it. */
    @PostMapping("/payments")
    public ResponseEntity<Map<String, Object>> pay(@RequestHeader(IDEMPOTENCY_KEY) String key,
                                                   @RequestBody Map<String, Object> payment,
                                                   @RequestParam(defaultValue = "0") long delayMs) {
        state.hit(PAYMENT_COUNTER);
        Map<String, Object> stored = payments.computeIfAbsent(key, k -> Map.of("key", k, "amount",
                payment.getOrDefault("amount", 0), "status", "APPLIED"));
        FaultController.sleep(delayMs);
        return ResponseEntity.status(HttpStatus.CREATED).body(stored);
    }

    /** Reconciliation lookup: 200 if the payment with this key was applied, 404 otherwise. */
    @GetMapping("/payments/by-key/{key}")
    public ResponseEntity<Map<String, Object>> lookup(@PathVariable String key) {
        Map<String, Object> payment = payments.get(key);
        return payment == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(payment);
    }

    private static final class Operation {
        private final int pollsUntilDone;
        private final boolean fails;
        private final AtomicInteger polls = new AtomicInteger();

        Operation(int pollsUntilDone, boolean fails) {
            this.pollsUntilDone = pollsUntilDone;
            this.fails = fails;
        }
    }
}

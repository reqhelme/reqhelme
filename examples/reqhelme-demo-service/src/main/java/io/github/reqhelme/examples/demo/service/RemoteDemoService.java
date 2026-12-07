package io.github.reqhelme.examples.demo.service;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.convert.TypeRef;
import io.github.reqhelme.client.remote.LookupResult;
import io.github.reqhelme.client.remote.Reconciliation;
import io.github.reqhelme.client.remote.RemoteOperation;
import io.github.reqhelme.client.remote.RemoteOperationPolicy;
import io.github.reqhelme.client.remote.RemoteState;
import io.github.reqhelme.examples.demo.dto.DemoResult;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

/** 202 polling, idempotency keys and reconciliation of an unknown outcome. */
@Service
public class RemoteDemoService {

    private static final TypeRef<Map<String, Object>> JSON_OBJECT = new TypeRef<>() {
    };
    private static final String STATE = "state";
    private static final String FAILED = "FAILED";
    private static final int NOT_FOUND = 404;

    private final ReqHelmeClient customers;
    private final RemoteOperationPolicy<Map<String, Object>> reports = RemoteOperationPolicy.builder(JSON_OBJECT)
            .state(response -> response.status().value() == 202 ? RemoteState.PENDING
                    : FAILED.equals(response.body() == null ? null : response.body().get(STATE)) ? RemoteState.FAILED
                    : RemoteState.SUCCEEDED)
            .interval(Duration.ofMillis(200))
            .maxInterval(Duration.ofSeconds(1))
            .honorRetryAfter(false, Duration.ofSeconds(5))
            .operationTimeout(Duration.ofSeconds(10))
            .build();

    public RemoteDemoService(@Qualifier("customers") ReqHelmeClient customers) {
        this.customers = customers;
    }

    public DemoResult operation(int pollsUntilDone) {
        long start = System.nanoTime();
        RemoteOperation<Map<String, Object>> operation = RemoteOperation.submit(customers,
                customers.post().uri("/operations?pollsUntilDone={n}", pollsUntilDone)
                        .idempotencyKey("report-" + UUID.randomUUID()), reports);
        Map<String, Object> result = operation.awaitResult(JSON_OBJECT);
        return DemoResult.of("REMOTE-001", start, Map.of("statusUri", operation.statusUri().getPath(),
                "result", result), "202 -> polled until done -> result fetched from Location");
    }

    /**
     * The payment is applied but answers after 2s while the client waits 500ms: the outcome is
     * unknown, so the lookup by idempotency key settles it instead of paying twice.
     */
    public DemoResult reconciliation() {
        long start = System.nanoTime();
        String key = "payment-" + UUID.randomUUID();
        Reconciliation.Result<Map<String, Object>> result = Reconciliation
                .<Map<String, Object>>attempt(() -> customers.post().uri("/payments?delayMs=2000")
                        .idempotencyKey(key).timeout(Duration.ofMillis(500)).body(Map.of("amount", 25))
                        .retrieve().body(JSON_OBJECT))
                .lookup(() -> customers.get().uri("/payments/by-key/{key}", key)
                        .exchange((request, response) -> response.status().value() == NOT_FOUND
                                ? LookupResult.<Map<String, Object>>absent()
                                : LookupResult.found(response.bodyTo(JSON_OBJECT))))
                .budget(Duration.ofSeconds(3))
                .execute();
        return DemoResult.of("REMOTE-002", start, Map.of("path", result.path().name(), "payment", result.value()),
                "path RECONCILED; downstream payments.submit counted once");
    }
}

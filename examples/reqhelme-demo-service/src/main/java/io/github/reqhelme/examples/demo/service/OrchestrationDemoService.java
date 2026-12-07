package io.github.reqhelme.examples.demo.service;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.convert.TypeRef;
import io.github.reqhelme.client.orchestration.OrderedExecutor;
import io.github.reqhelme.client.orchestration.Parallel;
import io.github.reqhelme.client.orchestration.ParallelFailureException;
import io.github.reqhelme.client.orchestration.ParallelResult;
import io.github.reqhelme.client.orchestration.RequestScope;
import io.github.reqhelme.client.orchestration.Sequence;
import io.github.reqhelme.client.orchestration.Step;
import io.github.reqhelme.examples.demo.dto.Customer;
import io.github.reqhelme.examples.demo.dto.DemoResult;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;

/** Scopes, sequences, parallel groups and per-key ordering. */
@Service
public class OrchestrationDemoService {

    private static final TypeRef<Map<String, Object>> JSON_OBJECT = new TypeRef<>() {
    };
    private static final String TENANT_HEADER = "X-Tenant";

    private final ReqHelmeClient customers;
    private final OrderedExecutor ledger;
    private final Sequence<Map<String, Object>> customerThenProfile;

    public OrchestrationDemoService(@Qualifier("customers") ReqHelmeClient customers, OrderedExecutor ledger) {
        this.customers = customers;
        this.ledger = ledger;
        this.customerThenProfile = Sequence
                .start("customer", () -> customers.get().uri("/customers/1").retrieve().body(Customer.class))
                .then("orders", customer -> customers.get().uri("/echo?customer={id}", customer.id())
                        .retrieve().body(JSON_OBJECT));
    }

    /** One deadline and one tenant header for every request in the block, on any client. */
    public DemoResult scope() {
        long start = System.nanoTime();
        Map<String, Object> echo = RequestScope.builder().timeout(Duration.ofSeconds(2)).header(TENANT_HEADER, "scoped")
                .call(() -> customers.get().uri("/echo").retrieve().body(JSON_OBJECT));
        return DemoResult.of("ORCH-001", start, echo, "tenant comes from the scope");
    }

    public DemoResult sequence() {
        long start = System.nanoTime();
        return DemoResult.of("ORCH-002", start, customerThenProfile.execute(Duration.ofSeconds(3)),
                "second step uses the first step's result; one shared 3s budget");
    }

    /** Three calls in parallel; the optional slow one may fail without failing the group. */
    public DemoResult parallel(long slowMs) {
        long start = System.nanoTime();
        Step<Customer> first = Step.required("customer-1", () -> customers.get().uri("/customers/1").retrieve()
                .body(Customer.class));
        Step<Customer> second = Step.required("customer-2", () -> customers.get().uri("/customers/2").retrieve()
                .body(Customer.class));
        Step<Map<String, Object>> slow = Step.optional("slow", () -> customers.get()
                .uri("/faults/delay?ms={ms}", slowMs).retrieve().body(JSON_OBJECT));
        try {
            ParallelResult result = Parallel.builder().timeout(Duration.ofSeconds(1)).run(first, second, slow);
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("customer-1", result.get(first));
            value.put("customer-2", result.get(second));
            value.put("slow", result.status(slow).name());
            value.put("groupMs", result.elapsed().toMillis());
            return DemoResult.of("ORCH-003", start, value, "wall time below the sum of the steps");
        } catch (ParallelFailureException e) {
            return DemoResult.of("ORCH-003", start, e.getResult().outcomes().keySet(), "required step failed");
        }
    }

    /** Writes for one account run in submission order; different accounts run concurrently. */
    public DemoResult orderedByKey() {
        long start = System.nanoTime();
        List<String> order = new CopyOnWriteArrayList<>();
        List<CompletableFuture<?>> futures = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            int entry = i;
            futures.add(ledger.submit("account-42", () -> {
                customers.get().uri("/echo?entry={n}", entry).retrieve().toBodilessEntity();
                order.add("account-42#" + entry);
                return entry;
            }));
        }
        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
        return DemoResult.of("ORCH-004", start, order, "entries 1..5 in order");
    }
}

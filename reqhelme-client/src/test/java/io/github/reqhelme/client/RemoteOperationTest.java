package io.github.reqhelme.client;

import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.remote.LookupResult;
import io.github.reqhelme.client.remote.Reconciliation;
import io.github.reqhelme.client.remote.RemoteOperation;
import io.github.reqhelme.client.remote.RemoteOperationException;
import io.github.reqhelme.client.remote.RemoteOperationPolicy;
import io.github.reqhelme.client.remote.RemoteResponse;
import io.github.reqhelme.client.remote.RemoteState;
import io.github.reqhelme.client.remote.UnknownOutcomeException;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ReqHelmeCancelledException;
import io.github.reqhelme.core.exception.ReqHelmeException;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RemoteOperationTest {

    private static final String TEXT = "text/plain";

    private LoopbackServer server;
    private ReqHelmeClient client;
    private final AtomicInteger polls = new AtomicInteger();
    private final AtomicInteger inFlight = new AtomicInteger();
    private final AtomicInteger maxInFlight = new AtomicInteger();
    private final AtomicInteger pendingPolls = new AtomicInteger(2);

    @BeforeEach
    void setUp() throws IOException {
        server = new LoopbackServer();
        server.on("/jobs", exchange -> {
            exchange.getResponseHeaders().set(HttpHeaders.LOCATION, "/jobs/1/status");
            LoopbackServer.respond(exchange, 202, TEXT, "accepted");
        });
        server.on("/jobs/1/status", exchange -> {
            int current = inFlight.incrementAndGet();
            maxInFlight.accumulateAndGet(current, Math::max);
            polls.incrementAndGet();
            LoopbackServer.sleep(20);
            inFlight.decrementAndGet();
            if (pendingPolls.getAndDecrement() > 0) {
                LoopbackServer.respond(exchange, 202, TEXT, "running");
            } else {
                exchange.getResponseHeaders().set(HttpHeaders.LOCATION, "/jobs/1/result");
                LoopbackServer.respond(exchange, 200, TEXT, "finished");
            }
        });
        server.respond("/jobs/1/result", 200, TEXT, "report");
        server.on("/evil", exchange -> {
            exchange.getResponseHeaders().set(HttpHeaders.LOCATION, "http://attacker.invalid/steal");
            LoopbackServer.respond(exchange, 202, TEXT, "accepted");
        });
        server.respond("/sync", 200, TEXT, "immediate");
        client = ReqHelmeClient.builder().baseUrl(server.baseUrl()).build();
    }

    @AfterEach
    void tearDown() {
        client.close();
        server.close();
    }

    private RemoteOperationPolicy.Builder<String> policy() {
        return RemoteOperationPolicy.builder(String.class).interval(Duration.ofMillis(30))
                .maxInterval(Duration.ofMillis(60)).operationTimeout(Duration.ofSeconds(5));
    }

    @Test
    void pollsUntilDoneAndFetchesResult() {
        RemoteOperation<String> op = RemoteOperation.submit(client, client.post().uri("/jobs"), policy().build());
        assertThat(op.state()).isEqualTo(RemoteState.PENDING);
        assertThat(op.acknowledgement().status().value()).isEqualTo(202);
        assertThat(op.statusUri().getPath()).isEqualTo("/jobs/1/status");
        assertThat(op.awaitResult(String.class)).isEqualTo("report");
        assertThat(op.state()).isEqualTo(RemoteState.SUCCEEDED);
        assertThat(polls).hasValue(3);
    }

    @Test
    void nothingPollsUntilAsked() {
        RemoteOperation.submit(client, client.post().uri("/jobs"), policy().build());
        LoopbackServer.sleep(150);
        assertThat(polls).hasValue(0);
    }

    @Test
    void immediateSuccessNeedsNoPolling() {
        RemoteOperation<String> op = RemoteOperation.submit(client, client.post().uri("/sync"), policy().build());
        assertThat(op.isDone()).isTrue();
        assertThat(op.await().body()).isEqualTo("immediate");
        assertThat(op.statusUri()).isNull();
    }

    @Test
    void operationBudgetEndsPollingAsPending() {
        pendingPolls.set(Integer.MAX_VALUE);
        RemoteOperation<String> op = RemoteOperation.submit(client, client.post().uri("/jobs"),
                policy().operationTimeout(Duration.ofMillis(300)).build());
        long start = System.nanoTime();
        assertThatThrownBy(op::await).isInstanceOfSatisfying(ReqHelmeTimeoutException.class,
                e -> assertThat(e.getRemoteOutcome()).isEqualTo(RemoteOutcome.PENDING));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
    }

    @Test
    void pollsNeverOverlap() throws Exception {
        pendingPolls.set(6);
        RemoteOperation<String> op = RemoteOperation.submit(client, client.post().uri("/jobs"),
                policy().interval(Duration.ofMillis(1)).maxInterval(Duration.ofMillis(1)).jitter(0).build());
        CompletableFuture<RemoteResponse<String>> async = op.awaitAsync();
        for (int i = 0; i < 5; i++) {
            Thread.ofVirtual().start(op::pollNow);
        }
        assertThat(async.get(5, TimeUnit.SECONDS).body()).isEqualTo("finished");
        assertThat(maxInFlight).hasValue(1);
    }

    @Test
    void foreignLocationIsRefused() {
        assertThatThrownBy(() -> RemoteOperation.submit(client, client.post().uri("/evil"), policy().build()))
                .isInstanceOf(RemoteOperationException.class).hasMessageContaining("allowed host");
    }

    @Test
    void localCancelStopsPolling() {
        pendingPolls.set(Integer.MAX_VALUE);
        RemoteOperation<String> op = RemoteOperation.submit(client, client.post().uri("/jobs"), policy().build());
        CompletableFuture<RemoteResponse<String>> async = op.awaitAsync();
        LoopbackServer.sleep(100);
        async.cancel(true);
        int seen = polls.get();
        LoopbackServer.sleep(200);
        assertThat(polls.get()).isLessThanOrEqualTo(seen + 1);
        assertThatThrownBy(op::await).isInstanceOf(ReqHelmeCancelledException.class);
    }

    @Test
    void resumeFromStoredStatusUri() {
        RemoteOperation<String> op = RemoteOperation.resume(client, URI.create(server.url("/jobs/1/status")),
                policy().build());
        assertThat(op.await().body()).isEqualTo("finished");
    }

    @Test
    void transientPollFailuresAreTolerated() {
        AtomicInteger calls = new AtomicInteger();
        server.on("/flaky/status", exchange -> {
            int n = calls.incrementAndGet();
            LoopbackServer.respond(exchange, n <= 2 ? 503 : 200, TEXT, n <= 2 ? "busy" : "ok");
        });
        RemoteOperation<String> op = RemoteOperation.resume(client, URI.create(server.url("/flaky/status")),
                policy().build());
        assertThat(op.await().body()).isEqualTo("ok");
    }

    @Test
    void bodyClassifierCanReportFailure() {
        server.respond("/failed/status", 200, TEXT, "FAILED");
        RemoteOperation<String> op = RemoteOperation.resume(client, URI.create(server.url("/failed/status")),
                policy().state(r -> "FAILED".equals(r.body()) ? RemoteState.FAILED : RemoteState.SUCCEEDED).build());
        assertThatThrownBy(op::await).isInstanceOfSatisfying(RemoteOperationException.class,
                e -> assertThat(e.getRemoteOutcome()).isEqualTo(RemoteOutcome.FAILED));
    }

    @Test
    void idempotencyKeyIsStableAcrossRetries() {
        AtomicInteger calls = new AtomicInteger();
        server.on("/payments", exchange -> LoopbackServer.respond(exchange,
                calls.incrementAndGet() == 1 ? 503 : 201, TEXT, "paid"));
        try (ReqHelmeClient retrying = ReqHelmeClient.builder().baseUrl(server.baseUrl()).retry().build()) {
            assertThat(retrying.post().uri("/payments").idempotencyKey("order-42").body("charge").retrieve()
                    .body(String.class)).isEqualTo("paid");
        }
        assertThat(server.requests()).filteredOn(r -> r.path().equals("/payments"))
                .extracting(r -> r.header(HttpHeaders.IDEMPOTENCY_KEY)).containsExactly("order-42", "order-42");
    }

    @Test
    void idempotencyKeyRejectsHeaderInjection() {
        assertThatThrownBy(() -> client.post().idempotencyKey("a\r\nX-Evil: 1"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unknownOutcomeIsReconciledNotResubmitted() {
        AtomicInteger submissions = new AtomicInteger();
        server.on("/slow-pay", exchange -> {
            submissions.incrementAndGet();
            LoopbackServer.sleep(1_000);
            LoopbackServer.respond(exchange, 201, TEXT, "late");
        });
        Reconciliation.Result<String> result = Reconciliation
                .attempt(() -> client.post().uri("/slow-pay").timeout(Duration.ofMillis(200)).body("x").retrieve()
                        .body(String.class))
                .lookup(() -> LookupResult.found("from-lookup"))
                .execute();
        assertThat(result.value()).isEqualTo("from-lookup");
        assertThat(result.path()).isEqualTo(Reconciliation.Path.RECONCILED);
        assertThat(((ReqHelmeException) result.originalFailure()).getRemoteOutcome()).isEqualTo(RemoteOutcome.UNKNOWN);
        assertThat(submissions).hasValue(1);
    }

    @Test
    void absentWithoutResubmitThrowsOriginal() {
        server.on("/slow-pay", exchange -> {
            LoopbackServer.sleep(1_000);
            LoopbackServer.respond(exchange, 201, TEXT, "late");
        });
        Reconciliation<String> reconciliation = Reconciliation
                .attempt(() -> client.post().uri("/slow-pay").timeout(Duration.ofMillis(200)).body("x").retrieve()
                        .body(String.class))
                .lookup(LookupResult::absent);
        assertThatThrownBy(reconciliation::execute).isInstanceOf(ReqHelmeTimeoutException.class);
    }

    @Test
    void stillUnknownAfterLookupsIsReported() {
        server.on("/slow-pay", exchange -> {
            LoopbackServer.sleep(1_000);
            LoopbackServer.respond(exchange, 201, TEXT, "late");
        });
        AtomicInteger lookups = new AtomicInteger();
        Reconciliation<String> reconciliation = Reconciliation
                .attempt(() -> client.post().uri("/slow-pay").timeout(Duration.ofMillis(200)).body("x").retrieve()
                        .body(String.class))
                .lookup(() -> {
                    lookups.incrementAndGet();
                    return LookupResult.unknown();
                })
                .lookups(3, Duration.ofMillis(10));
        assertThatThrownBy(reconciliation::execute).isInstanceOf(UnknownOutcomeException.class)
                .cause().isInstanceOf(ReqHelmeTimeoutException.class);
        assertThat(lookups).hasValue(3);
    }

    @Test
    void definiteFailuresAreNotReconciled() {
        server.respond("/reject", 422, TEXT, "invalid");
        AtomicInteger lookups = new AtomicInteger();
        Reconciliation<String> reconciliation = Reconciliation
                .attempt(() -> client.post().uri("/reject").body("x").retrieve().body(String.class))
                .lookup(() -> {
                    lookups.incrementAndGet();
                    return LookupResult.found("wrong");
                });
        assertThatThrownBy(reconciliation::execute).isInstanceOf(ReqHelmeException.class);
        assertThat(lookups).hasValue(0);
    }
}

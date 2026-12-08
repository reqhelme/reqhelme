package io.github.reqhelme.client;

import io.github.reqhelme.client.context.ContextPropagator;
import io.github.reqhelme.client.orchestration.OrderedExecutor;
import io.github.reqhelme.client.orchestration.Parallel;
import io.github.reqhelme.client.orchestration.ParallelFailureException;
import io.github.reqhelme.client.orchestration.ParallelResult;
import io.github.reqhelme.client.orchestration.RequestScope;
import io.github.reqhelme.client.orchestration.Sequence;
import io.github.reqhelme.client.orchestration.Step;
import io.github.reqhelme.core.CancellationReason;
import io.github.reqhelme.core.exception.AdmissionRejectedException;
import io.github.reqhelme.core.exception.ExecutorRejectedException;
import io.github.reqhelme.core.exception.ReqHelmeCancelledException;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import io.github.reqhelme.core.exception.TimeoutKind;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrchestrationTest {

    private static final String TENANT = "X-Tenant";

    private LoopbackServer server;
    private ReqHelmeClient client;

    @BeforeEach
    void setUp() throws IOException {
        server = new LoopbackServer();
        server.respond("/fast", 200, "text/plain", "fast");
        server.on("/slow", exchange -> {
            LoopbackServer.sleep(3_000);
            LoopbackServer.respond(exchange, 200, "text/plain", "slow");
        });
        server.on("/echo", exchange -> LoopbackServer.respond(exchange, 200, "text/plain",
                String.valueOf(exchange.getRequestHeaders().getFirst(TENANT))));
        server.respond("/fail", 500, "text/plain", "boom");
        client = ReqHelmeClient.builder().baseUrl(server.baseUrl()).timeout(Duration.ofSeconds(10)).build();
    }

    @AfterEach
    void tearDown() {
        client.close();
        server.close();
    }

    private String get(String path) {
        return client.get().uri(path).retrieve().body(String.class);
    }

    @Test
    void scopeDeadlineCapsEveryRequestInside() {
        long start = System.nanoTime();
        assertThatThrownBy(() -> RequestScope.call(Duration.ofMillis(300), () -> get("/slow")))
                .isInstanceOfSatisfying(ReqHelmeTimeoutException.class,
                        e -> assertThat(e.getKind()).isEqualTo(TimeoutKind.TOTAL));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
    }

    @Test
    void nestedScopeCannotExtendParent() {
        String remaining = RequestScope.call(Duration.ofMillis(500), () -> RequestScope.call(Duration.ofMinutes(5),
                () -> RequestScope.current().orElseThrow().remaining().compareTo(Duration.ofSeconds(1)) < 0 ? "capped" : "extended"));
        assertThat(remaining).isEqualTo("capped");
    }

    @Test
    void scopeHeadersApplyAndRequestHeadersWin() {
        RequestScope.builder().header(TENANT, "acme").run(() -> {
            assertThat(get("/echo")).isEqualTo("acme");
            assertThat(client.get().uri("/echo").header(TENANT, "other").retrieve().body(String.class))
                    .isEqualTo("other");
        });
        assertThat(get("/echo")).isEqualTo("null");
    }

    @Test
    void scopeRejectsCredentialHeaders() {
        assertThatThrownBy(() -> RequestScope.builder().header("authorization", "Bearer x"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void cancellingScopeAbortsInFlightRequest() {
        long start = System.nanoTime();
        assertThatThrownBy(() -> RequestScope.builder().run(() -> {
            RequestScope scope = RequestScope.current().orElseThrow();
            Thread.ofVirtual().start(() -> {
                LoopbackServer.sleep(200);
                scope.cancel();
            });
            get("/slow");
        })).isInstanceOfSatisfying(ReqHelmeCancelledException.class,
                e -> assertThat(e.getReason()).isEqualTo(CancellationReason.PARENT));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
    }

    @Test
    void asyncRequestCapturesScopeAtSubmission() {
        CompletableFuture<String> future = RequestScope.builder().timeout(Duration.ofMillis(300)).header(TENANT, "async")
                .call(() -> client.get().uri("/slow").retrieve().bodyAsync(String.class));
        assertThatThrownBy(() -> future.get(2, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                .cause().isInstanceOf(ReqHelmeTimeoutException.class);
    }

    @Test
    void sequencePassesResultsAndRecovers() {
        Sequence<Integer> sequence = Sequence.start("first", () -> get("/fast"))
                .then("length", String::length)
                .then("fail", n -> client.get().uri("/fail").retrieve().body(Integer.class))
                .recover(failure -> -1)
                .then("double", n -> n * 2);
        assertThat(sequence.execute(Duration.ofSeconds(5))).isEqualTo(-2);
        assertThat(sequence.execute(Duration.ofSeconds(5))).isEqualTo(-2);
        assertThat(sequence.describe()).isEqualTo("first -> length -> fail -> fail-recovery -> double");
    }

    @Test
    void sequenceStartsNoStepAfterDeadline() {
        AtomicInteger started = new AtomicInteger();
        Sequence<String> sequence = Sequence.start(() -> {
                    started.incrementAndGet();
                    LoopbackServer.sleep(400);
                    return "a";
                })
                .then(a -> {
                    started.incrementAndGet();
                    return a + "b";
                })
                .recover(failure -> "recovered");
        assertThatThrownBy(() -> sequence.execute(Duration.ofMillis(200))).isInstanceOf(ReqHelmeTimeoutException.class);
        assertThat(started).hasValue(1);
    }

    @Test
    void sequenceAsyncCanBeCancelled() {
        CompletableFuture<String> future = Sequence.start(() -> get("/slow")).executeAsync(Duration.ofSeconds(10));
        LoopbackServer.sleep(200);
        future.cancel(true);
        assertThat(future).isCancelled();
    }

    @Test
    void parallelWallTimeIsLessThanSum() {
        List<Step<String>> steps = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            steps.add(Step.required("s" + i, () -> {
                LoopbackServer.sleep(300);
                return get("/fast");
            }));
        }
        ParallelResult result = Parallel.builder().timeout(Duration.ofSeconds(5)).run(steps);
        assertThat(result.allSucceeded()).isTrue();
        assertThat(result.get(steps.getFirst())).isEqualTo("fast");
        assertThat(result.elapsed()).isLessThan(Duration.ofMillis(1_200));
    }

    @Test
    void requiredFailureFailsFastWithPartialResults() {
        Step<String> ok = Step.required("ok", () -> get("/fast"));
        Step<String> bad = Step.required("bad", () -> {
            LoopbackServer.sleep(100);
            return get("/fail");
        });
        Step<String> slow = Step.required("slow", () -> get("/slow"));
        long start = System.nanoTime();
        assertThatThrownBy(() -> Parallel.run(ok, bad, slow)).isInstanceOfSatisfying(ParallelFailureException.class, e -> {
            assertThat(e.getResult().get(ok)).isEqualTo("fast");
            assertThat(e.getResult().status(bad)).isEqualTo(ParallelResult.StepStatus.FAILED);
            assertThat(e.getResult().status(slow)).isEqualTo(ParallelResult.StepStatus.CANCELLED);
            assertThat(e.getCause()).isSameAs(e.getResult().failure(bad).orElseThrow());
        });
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
    }

    @Test
    void optionalFailureDoesNotFailGroup() {
        Step<String> ok = Step.required("ok", () -> get("/fast"));
        Step<String> bad = Step.optional("bad", () -> get("/fail"));
        ParallelResult result = Parallel.run(ok, bad);
        assertThat(result.get(ok)).isEqualTo("fast");
        assertThat(result.find(bad)).isEmpty();
        assertThat(result.failure(bad)).isPresent();
        assertThat(result.allSucceeded()).isFalse();
    }

    @Test
    void groupNeverOutlivesItsDeadline() {
        Step<String> stuck = Step.required("stuck", () -> {
            LoopbackServer.sleep(5_000);
            return "late";
        });
        long start = System.nanoTime();
        assertThatThrownBy(() -> Parallel.builder().timeout(Duration.ofMillis(300)).run(stuck))
                .isInstanceOf(ParallelFailureException.class).cause().isInstanceOf(ReqHelmeTimeoutException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
    }

    @Test
    void nestedGroupsWithTightConcurrencyDoNotDeadlock() {
        List<Step<Integer>> outer = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            outer.add(Step.required("outer-" + i, () -> {
                List<Step<String>> inner = new ArrayList<>();
                for (int j = 0; j < 10; j++) {
                    inner.add(Step.required("inner-" + j, () -> get("/fast")));
                }
                return Parallel.builder().maxConcurrency(1).run(inner).outcomes().size();
            }));
        }
        ParallelResult result = Parallel.builder().timeout(Duration.ofSeconds(20)).maxConcurrency(2).run(outer);
        assertThat(result.allSucceeded()).isTrue();
        assertThat(result.get(outer.getLast())).isEqualTo(10);
    }

    @Test
    void sameKeyRunsInAcceptanceOrderDifferentKeysConcurrently() throws Exception {
        OrderedExecutor executor = OrderedExecutor.builder().build();
        List<String> order = new CopyOnWriteArrayList<>();
        CountDownLatch otherKeyRan = new CountDownLatch(1);
        List<CompletableFuture<?>> futures = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            int n = i;
            futures.add(executor.submit("a", () -> {
                if (n == 0) {
                    try {
                        assertThat(otherKeyRan.await(2, TimeUnit.SECONDS)).isTrue();
                    } catch (InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                }
                order.add("a" + n);
                return n;
            }));
        }
        futures.add(executor.submit("b", () -> {
            otherKeyRan.countDown();
            return 0;
        }));
        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).get(5, TimeUnit.SECONDS);
        List<String> expected = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            expected.add("a" + i);
        }
        assertThat(order).containsExactlyElementsOf(expected);
        awaitIdle(executor);
    }

    @Test
    void queuedTaskTimesOutWithoutRunning() throws Exception {
        OrderedExecutor executor = OrderedExecutor.builder().queueTimeout(Duration.ofMillis(200)).build();
        AtomicInteger ran = new AtomicInteger();
        CompletableFuture<String> first = executor.submit("k", () -> {
            LoopbackServer.sleep(600);
            return "first";
        });
        CompletableFuture<String> second = executor.submit("k", () -> {
            ran.incrementAndGet();
            return "second";
        });
        assertThatThrownBy(() -> second.get(2, TimeUnit.SECONDS)).cause()
                .isInstanceOfSatisfying(ReqHelmeTimeoutException.class,
                        e -> assertThat(e.getKind()).isEqualTo(TimeoutKind.EXECUTOR_QUEUE));
        assertThat(first.get(2, TimeUnit.SECONDS)).isEqualTo("first");
        assertThat(ran).hasValue(0);
        awaitIdle(executor);
    }

    @Test
    void haltKeyFailsQueuedTasksAfterAFailure() {
        OrderedExecutor executor = OrderedExecutor.builder()
                .failurePolicy(OrderedExecutor.FailurePolicy.HALT_KEY).build();
        CompletableFuture<String> failing = executor.submit("k", () -> {
            LoopbackServer.sleep(200);
            throw new IllegalStateException("boom");
        });
        CompletableFuture<String> behind = executor.submit("k", () -> "never");
        assertThatThrownBy(() -> failing.get(2, TimeUnit.SECONDS)).cause().isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> behind.get(2, TimeUnit.SECONDS)).cause()
                .isInstanceOf(ReqHelmeCancelledException.class);
        assertThat(executor.submit("k", () -> "again").join()).isEqualTo("again");
    }

    @Test
    void boundsAreEnforced() {
        OrderedExecutor executor = OrderedExecutor.builder().maxQueuedPerKey(1).maxKeys(2).build();
        CountDownLatch release = new CountDownLatch(1);
        executor.submit("a", () -> await(release));
        executor.submit("a", () -> "queued");
        assertThatThrownBy(() -> executor.submit("a", () -> "full").join()).cause()
                .isInstanceOf(AdmissionRejectedException.class);
        executor.submit("b", () -> await(release));
        assertThatThrownBy(() -> executor.submit("c", () -> "too many").join()).cause()
                .isInstanceOf(AdmissionRejectedException.class);
        release.countDown();
        executor.close();
        assertThatThrownBy(() -> executor.submit("a", () -> "closed").join()).cause()
                .isInstanceOf(AdmissionRejectedException.class);
    }

    @Test
    void cancellingFutureCancelsQueuedTask() throws Exception {
        OrderedExecutor executor = OrderedExecutor.builder().build();
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger ran = new AtomicInteger();
        CompletableFuture<String> first = executor.submit("k", () -> await(release));
        CompletableFuture<String> second = executor.submit("k", () -> {
            ran.incrementAndGet();
            return "second";
        });
        second.cancel(true);
        assertThat(executor.queuedTasks()).isZero();
        release.countDown();
        assertThat(first.get(2, TimeUnit.SECONDS)).isEqualTo("released");
        assertThat(ran).hasValue(0);
        awaitIdle(executor);
    }

    private static String await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return "released";
    }

    private static void awaitIdle(OrderedExecutor executor) {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (executor.activeKeys() > 0 && System.nanoTime() < until) {
            LoopbackServer.sleep(10);
        }
        assertThat(executor.activeKeys()).isZero();
        assertThat(executor.queuedTasks()).isZero();
    }

    @Test
    void asyncSequencesRestoreTheCallersContext() throws Exception {
        ThreadLocal<String> tenant = new ThreadLocal<>();
        tenant.set("acme");
        try {
            CompletableFuture<String> future = Sequence.start(tenant::get)
                    .then(value -> value + "/" + tenant.get())
                    .executeAsync(Duration.ofSeconds(5), Executors.newVirtualThreadPerTaskExecutor(),
                            List.of(ContextPropagator.threadLocal(tenant)));
            assertThat(future.get(5, TimeUnit.SECONDS)).isEqualTo("acme/acme");
        } finally {
            tenant.remove();
        }
    }

    @Test
    void rejectedAsyncSequencesFailWithExecutorRejectedException() {
        CompletableFuture<String> future = Sequence.start(() -> "never")
                .executeAsync(Duration.ofSeconds(5), task -> {
                    throw new RejectedExecutionException("saturated");
                });
        assertThatThrownBy(() -> future.get(5, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(ExecutorRejectedException.class);
    }
}

package io.github.reqhelme.client;

import io.github.reqhelme.core.CancellationReason;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ReqHelmeCancelledException;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import io.github.reqhelme.core.exception.TimeoutKind;
import io.github.reqhelme.core.exception.TransportException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeadlineAndCancellationTest {

    private static final Duration SLACK = Duration.ofMillis(1500);

    private LoopbackServer server;
    private ReqHelmeClient client;

    @BeforeEach
    void setUp() throws IOException {
        server = new LoopbackServer();
        client = ReqHelmeClient.create(server.baseUrl());
    }

    @AfterEach
    void tearDown() {
        client.close();
        server.close();
    }

    @Test
    void delayedHeadersHitTheTotalDeadline() {
        server.on("/slow", LoopbackServer.delayedHeaders(5_000, "late"));
        long start = System.nanoTime();
        assertThatThrownBy(() -> client.get().uri("/slow").timeout(Duration.ofMillis(300))
                .retrieve().body(String.class))
                .isInstanceOfSatisfying(ReqHelmeTimeoutException.class, e -> {
                    assertThat(e.getKind()).isEqualTo(TimeoutKind.TOTAL);
                    assertThat(e.getRemoteOutcome()).isEqualTo(RemoteOutcome.UNKNOWN);
                });
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(300).plus(SLACK));
    }

    @Test
    void trickleBodyCannotEvadeTheTotalDeadline() {
        // one byte every 100 ms keeps the read-inactivity timer happy; only the total deadline can stop it
        server.on("/trickle", LoopbackServer.trickle(100, 100));
        long start = System.nanoTime();
        assertThatThrownBy(() -> client.get().uri("/trickle").timeout(Duration.ofMillis(800))
                .retrieve().body(String.class))
                .isInstanceOfSatisfying(ReqHelmeTimeoutException.class,
                        e -> assertThat(e.getKind()).isEqualTo(TimeoutKind.TOTAL));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(800).plus(SLACK));
    }

    @Test
    void readInactivityIsReportedSeparately() {
        server.on("/stall", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write('a');
            exchange.getResponseBody().flush();
            LoopbackServer.sleep(5_000);
        });
        ReqHelmeClient strict = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .readInactivityTimeout(Duration.ofMillis(300)).build();
        try {
            assertThatThrownBy(() -> strict.get().uri("/stall").retrieve().body(String.class))
                    .isInstanceOfSatisfying(ReqHelmeTimeoutException.class,
                            e -> assertThat(e.getKind()).isEqualTo(TimeoutKind.READ_INACTIVITY));
        } finally {
            strict.close();
        }
    }

    @Test
    void asyncFutureCompletesAtTheDeadlineEvenIfWorkIsStuck() {
        server.on("/slow", LoopbackServer.delayedHeaders(5_000, "late"));
        CompletableFuture<String> future = client.get().uri("/slow").timeout(Duration.ofMillis(300))
                .retrieve().bodyAsync(String.class);
        long start = System.nanoTime();
        assertThatThrownBy(() -> future.get(5, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(ReqHelmeTimeoutException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(300).plus(SLACK));
    }

    @Test
    void cancellingTheFutureCancelsTheRequest() throws Exception {
        server.on("/slow", LoopbackServer.delayedHeaders(5_000, "late"));
        CompletableFuture<String> future = client.get().uri("/slow").timeout(Duration.ofSeconds(10))
                .retrieve().bodyAsync(String.class);
        Thread.sleep(200);
        assertThat(future.cancel(true)).isTrue();
        assertThat(future.isCancelled()).isTrue();
    }

    @Test
    void interruptedCallerGetsCancellationAndKeepsInterruptFlag() throws Exception {
        server.on("/slow", LoopbackServer.delayedHeaders(5_000, "late"));
        CompletableFuture<Throwable> outcome = new CompletableFuture<>();
        Thread caller = Thread.ofVirtual().start(() -> {
            try {
                client.get().uri("/slow").timeout(Duration.ofSeconds(10)).retrieve().body(String.class);
                outcome.complete(null);
            } catch (RuntimeException e) {
                outcome.complete(Thread.currentThread().isInterrupted() ? e : new AssertionError("flag lost", e));
            }
        });
        Thread.sleep(200);
        caller.interrupt();
        Throwable failure = outcome.get(5, TimeUnit.SECONDS);
        assertThat(failure).isInstanceOfSatisfying(ReqHelmeCancelledException.class,
                e -> assertThat(e.getReason()).isEqualTo(CancellationReason.INTERRUPTED));
    }

    @Test
    void connectionRefusedIsNotSent() throws IOException {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        assertThatThrownBy(() -> ReqHelmeClient.create().get().uri("http://127.0.0.1:" + port + "/x")
                .retrieve().body(String.class))
                .isInstanceOfSatisfying(TransportException.class, e -> {
                    assertThat(e.getKind()).isEqualTo(TransportException.Kind.CONNECT);
                    assertThat(e.getRemoteOutcome()).isEqualTo(RemoteOutcome.NOT_SENT);
                });
    }

    @Test
    void permitsAreReleasedAfterTimeouts() {
        server.on("/slow", LoopbackServer.delayedHeaders(2_000, "late"));
        server.respond("/fast", 200, "text/plain", "ok");
        ReqHelmeClient single = ReqHelmeClient.builder().baseUrl(server.baseUrl())
                .maxConcurrentRequests(1).build();
        try {
            for (int i = 0; i < 3; i++) {
                assertThatThrownBy(() -> single.get().uri("/slow").timeout(Duration.ofMillis(100))
                        .retrieve().body(String.class)).isInstanceOf(ReqHelmeTimeoutException.class);
            }
            assertThat(single.get().uri("/fast").retrieve().body(String.class)).isEqualTo("ok");
        } finally {
            single.close();
        }
    }
}
